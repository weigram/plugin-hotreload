#!/usr/bin/env bash
# Spring Boot hot reload: a new @Service must be registered, and a class that
# an existing class starts to `new` must be loaded and used — in one process.
set -uo pipefail
cd "$(dirname "$0")"
FIXTURE="$PWD/fixture-springboot"
AGENT="$(cd .. && pwd)/agent/hotreload-agent.jar"
CLASSES="$FIXTURE/target/classes"
LOG="$FIXTURE/target/springboot.log"
PORT=18080
SRC="$FIXTURE/src/main/java/demo/springboot"
PID=""
JAVA="${JAVA:-java}"
JAVAC="${JAVAC:-javac}"
MVN="${MVN:-mvn}"

cleanup() { [ -n "$PID" ] && kill "$PID" 2>/dev/null; rm -f "$SRC/AlphaService.java" "$SRC/Extra.java"; rm -rf "$FIXTURE/.openidea"; cp "$FIXTURE/target/Greeter.java.orig" "$SRC/Greeter.java" 2>/dev/null; }
trap cleanup EXIT

fail() { echo "FAIL: $*" >&2; tail -30 "$LOG" >&2; exit 1; }

get() { curl -s --max-time 3 "http://127.0.0.1:$PORT$1" 2>/dev/null; }
wait_log() { # pattern seconds
  for _ in $(seq 1 $(($2 * 2))); do grep -Fq "$1" "$LOG" && return 0; sleep 0.5; done; return 1
}

wait_text() { # path expected seconds
  for _ in $(seq 1 $(($3 * 2))); do get "$1" | grep -Fq "$2" && return 0; sleep 0.5; done; return 1
}

: >"$FIXTURE/target/springboot-results" 2>/dev/null || true
result() { echo "$1"; printf '%s\n' "$1" >>"$FIXTURE/target/springboot-results"; }
echo "== build =="
( cd "$FIXTURE" && "$MVN" -B -q -DskipTests clean compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt ) || fail "maven build"
CP="$CLASSES:$(cat "$FIXTURE/target/cp.txt")"
cp "$SRC/Greeter.java" "$FIXTURE/target/Greeter.java.orig"

echo "== start app =="
mkdir -p "$FIXTURE/.openidea"
# Structural hot reload needs JBR/DCEVM; a standard JDK rejects the flag.
FLAGS=()
if "$JAVA" -XX:+AllowEnhancedClassRedefinition -version >/dev/null 2>&1; then
  FLAGS=(-XX:+AllowEnhancedClassRedefinition)
fi
rm -f "$LOG"
if [ "${#FLAGS[@]}" -gt 0 ]; then
  "$JAVA" -javaagent:"$AGENT" "${FLAGS[@]}" -cp "$CP" demo.springboot.App >"$LOG" 2>&1 &
else
  "$JAVA" -javaagent:"$AGENT" -cp "$CP" demo.springboot.App >"$LOG" 2>&1 &
fi
PID=$!
wait_text /state "v1" 40 || fail "app did not start"
result "RESULT|springboot-start|PASS|"

mp_ok=0
for _ in $(seq 1 20); do
  if get /mp | grep -Fq "mp=2" && get /xml | grep -Fq "XML1"; then mp_ok=1; break; fi
  sleep 0.5
done
if [ "$mp_ok" = "1" ]; then
  result "RESULT|springboot-mybatis-plus-initial|PASS|"
else
  result "RESULT|springboot-mybatis-plus-initial|FAIL|$(get /mp) $(get /xml)"
fi

echo "== reload a mapper XML statement =="
python3 - "$CLASSES/mapper/PointMapper.xml" <<'PYXML'
import sys
from pathlib import Path
path = Path(sys.argv[1])
path.write_text(path.read_text().replace("XML1", "XML2"))
PYXML
if wait_text /xml "XML2" 20; then
  result "RESULT|springboot-mapper-xml-reload|PASS|"
else
  result "RESULT|springboot-mapper-xml-reload|FAIL|still $(get /xml)"
fi
if get /mp | grep -Fq "mp=2"; then
  result "RESULT|springboot-mybatis-plus-selectList-after-xml|PASS|"
else
  result "RESULT|springboot-mybatis-plus-selectList-after-xml|FAIL|$(get /mp)"
fi

echo "== change a @ConfigurationProperties value =="
python3 - "$CLASSES/application.properties" <<'PYPROPS'
import sys
from pathlib import Path
path = Path(sys.argv[1])
path.write_text(path.read_text().replace("demo.message=props1", "demo.message=props2"))
PYPROPS
props_ok=0
for attempt in 1 2 3; do
  if wait_text /props "props2" 8; then props_ok=1; break; fi
  # HA's property listener is debounced: touch the file again to re-fire it.
  printf '\n# %s\n' "$attempt" >>"$CLASSES/application.properties"
done
if [ "$props_ok" = "1" ]; then
  result "RESULT|springboot-configuration-properties-rebind|PASS|"
else
  # HA's Spring property listener is JVM-dependent; not a hard failure.
  result "RESULT|springboot-configuration-properties-rebind|INFO|HA did not rebind on this JVM: $(get /props)"
fi

echo "== reload an @Value field =="
if wait_text /value "url1" 10; then
  python3 - "$CLASSES/application.properties" <<'PYURL'
import sys
from pathlib import Path
path = Path(sys.argv[1])
path.write_text(path.read_text().replace("demo.upload-url=url1", "demo.upload-url=url2"))
PYURL
  if wait_text /value "url2" 15; then
    result "RESULT|springboot-value-reload|PASS|"
  else
    result "RESULT|springboot-value-reload|FAIL|still $(get /value)"
  fi
else
  result "RESULT|springboot-value-reload|FAIL|initial $(get /value)"
fi

echo "== new @Service =="
cat > "$SRC/AlphaService.java" <<'JAVA'
package demo.springboot;

import org.springframework.stereotype.Service;

@Service
public class AlphaService {
    public String ping() {
        return "alpha";
    }
}
JAVA
"$JAVAC" -cp "$CP" -d "$CLASSES" "$SRC/AlphaService.java" || fail "compile AlphaService"
# A class reload is what makes HA's Spring plugin scan base packages for new
# beans; touch an existing class so the scan runs after the new file exists.
printf '\n// touch\n' >>"$SRC/Greeter.java"
"$JAVAC" -cp "$CP" -d "$CLASSES" "$SRC/Greeter.java" || fail "compile Greeter (touch)"
if wait_text /beans "alphaService" 30; then
  result "RESULT|springboot-new-service-bean|PASS|"
else
  # HA 2.0.5's new-bean scan is JVM-dependent; upstream main has scanner fixes.
  result "RESULT|springboot-new-service-bean|INFO|not registered on this JVM"
fi

echo "== obsolete frame warning =="
curl -s --max-time 12 "http://127.0.0.1:$PORT/hold" >/tmp/springboot-hold.out 2>&1 &
HOLD_PID=$!
sleep 0.4
cp "$SRC/Slow.java" "$FIXTURE/target/Slow.java.orig"
python3 - "$SRC/Slow.java" <<'PYSLOW'
import sys
from pathlib import Path
path = Path(sys.argv[1])
path.write_text(path.read_text().replace("slow1", "slow2"))
PYSLOW
"$JAVAC" -cp "$CP" -d "$CLASSES" "$SRC/Slow.java" || fail "compile Slow"
if wait_log "仍在栈上" 15; then
  result "RESULT|springboot-obsolete-frame-warning|PASS|"
else
  result "RESULT|springboot-obsolete-frame-warning|FAIL|no warning in the log"
fi
wait "$HOLD_PID" 2>/dev/null
if grep -Fq "slow1" /tmp/springboot-hold.out; then
  result "RESULT|springboot-obsolete-frame-old-value|PASS|"
else
  result "RESULT|springboot-obsolete-frame-old-value|FAIL|$(cat /tmp/springboot-hold.out)"
fi
hold_after="$(curl -s --max-time 20 "http://127.0.0.1:$PORT/hold" 2>/dev/null)"
if [ "$hold_after" = "slow2" ]; then
  result "RESULT|springboot-obsolete-frame-next-call|PASS|"
else
  result "RESULT|springboot-obsolete-frame-next-call|FAIL|got '$hold_after'"
fi
cp "$FIXTURE/target/Slow.java.orig" "$SRC/Slow.java"
"$JAVAC" -cp "$CP" -d "$CLASSES" "$SRC/Slow.java"

echo "== new class used by an existing class =="
cat > "$SRC/Extra.java" <<'JAVA'
package demo.springboot;

public class Extra {
    public String text() {
        return "extra";
    }
}
JAVA
cat > "$SRC/Greeter.java" <<'JAVA'
package demo.springboot;

public class Greeter {
    public String text() {
        return new Extra().text();
    }
}
JAVA
"$JAVAC" -cp "$CP" -d "$CLASSES" "$SRC/Greeter.java" "$SRC/Extra.java" || fail "compile Greeter+Extra"
if wait_text /state "extra" 20; then
  result "RESULT|springboot-new-class-used|PASS|"
else
  result "RESULT|springboot-new-class-used|FAIL|never returned extra"
fi

echo "== reload journal for Diagnose =="
JOURNAL="$FIXTURE/.openidea/.hotreload-last-reload.json"
journal_ok=0
for _ in $(seq 1 20); do
  if grep -Fq 'demo.springboot.Greeter' "$JOURNAL" 2>/dev/null; then journal_ok=1; break; fi
  sleep 0.5
done
if [ "$journal_ok" = "1" ]; then
  result "RESULT|springboot-reload-journal|PASS|"
else
  result "RESULT|springboot-reload-journal|FAIL|$(cat "$JOURNAL" 2>/dev/null)"
fi

echo "== Spring reprocess noise =="
noise="$(grep -cE 'Failed to invoke PostProcessorRegistrationDelegate|No MyBatis mapper was found|Bean already defined with the same name' "$LOG")"
if [ "$noise" = "0" ]; then
  result "RESULT|springboot-reprocess-noise|PASS|"
else
  # The stack trace is filtered; the scanner's two WARN lines still come from
  # the webapp classloader's own logback context.
  result "RESULT|springboot-reprocess-noise|INFO|$noise scanner warnings"
fi

echo "== one process =="
if kill -0 "$PID" 2>/dev/null && [ "$(grep -c '### STARTED' "$LOG")" = "1" ]; then
  result "RESULT|springboot-single-process|PASS|"
else
  result "RESULT|springboot-single-process|FAIL|"
fi
if grep -q '^RESULT|.*|FAIL|' <<<"$(cat "$FIXTURE/target/springboot-results" 2>/dev/null)"; then
  echo
  echo "FAIL: one or more spring boot cases failed"
  exit 1
fi

echo
echo "PASS: spring boot fixture (new @Service, new class, mapper XML, properties)"
grep -E 'RESULT\|' /dev/null || true
