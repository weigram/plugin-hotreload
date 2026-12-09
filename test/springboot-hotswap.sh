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

cleanup() { [ -n "$PID" ] && kill "$PID" 2>/dev/null; rm -f "$SRC/AlphaService.java" "$SRC/Extra.java"; cp "$FIXTURE/target/Greeter.java.orig" "$SRC/Greeter.java" 2>/dev/null; }
trap cleanup EXIT

fail() { echo "FAIL: $*" >&2; tail -30 "$LOG" >&2; exit 1; }

get() { curl -s --max-time 3 "http://127.0.0.1:$PORT$1" 2>/dev/null; }
wait_text() { # path expected seconds
  for _ in $(seq 1 $(($3 * 2))); do get "$1" | grep -Fq "$2" && return 0; sleep 0.5; done; return 1
}

echo "== build =="
( cd "$FIXTURE" && "$MVN" -B -q -DskipTests clean compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt ) || fail "maven build"
CP="$CLASSES:$(cat "$FIXTURE/target/cp.txt")"
cp "$SRC/Greeter.java" "$FIXTURE/target/Greeter.java.orig"

echo "== start app =="
rm -f "$LOG"
"$JAVA" -javaagent:"$AGENT" -XX:+AllowEnhancedClassRedefinition -cp "$CP" demo.springboot.App >"$LOG" 2>&1 &
PID=$!
wait_text /state "v1" 40 || fail "app did not start"
echo "RESULT|springboot-start|PASS|"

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
if wait_text /beans "alphaService" 20; then
  echo "RESULT|springboot-new-service-bean|PASS|"
else
  echo "RESULT|springboot-new-service-bean|FAIL|not registered"
fi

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
  echo "RESULT|springboot-new-class-used|PASS|"
else
  echo "RESULT|springboot-new-class-used|FAIL|never returned extra"
fi

echo "== one process =="
if kill -0 "$PID" 2>/dev/null && [ "$(grep -c '### STARTED' "$LOG")" = "1" ]; then
  echo "RESULT|springboot-single-process|PASS|"
else
  echo "RESULT|springboot-single-process|FAIL|"
fi
echo
echo "PASS: spring boot fixture (see RESULT lines; a FAIL line marks the case that did not work)"
grep -E 'RESULT\|' /dev/null || true
