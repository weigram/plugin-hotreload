# Hot Reload for OpenIDEA

English | [简体中文](README.zh-CN.md)

Java and MyBatis XML hot reload for OpenIDEA. Save a Java file or a MyBatis mapper XML and the plugin builds the module and reloads classes or mapper statements in the running JVM — no application restart. The implementation approach references the [HotSwapHelper](https://github.com/gejun123456/HotSwapHelper) project.

The class-redefinition and Spring engine is [HotSwapAgent 2.0.5](https://github.com/HotswapProjects/HotswapAgent). This project adds the OpenIDEA integration: `javaAgents` injection, MyBatis XML reload, JDK module opening, safe Spring XML handling, and the IDE build loop.

Plugin ID: `weigram.hotreload`

Requires **OpenIDEA 0.1.62** (Plugin API 1.25).

## Recommended JDK: JBR or DCEVM

A standard JDK is enough for method bodies, Mapper XML, and adding/removing class annotations. Use **JetBrains Runtime (JBR)** or **DCEVM** when you need structural changes: add/remove methods or fields, add interfaces, or change method signatures.

| Change | Standard JDK | JBR / DCEVM |
| --- | --- | --- |
| Method body | ✅ | ✅ |
| Mapper XML | ✅ | ✅ |
| Add/remove class annotation | ✅ | ✅ |
| Add/remove method or field | ❌ | ✅ |
| Add interface | ❌ | ✅ |
| Remove/replace interface | ❌ | JBR 21/25 only |
| Replace superclass | ❌ | ❌ (restart required) |
| Change method signature | ❌ | ✅ |

### Download

- **JBR** — [JetBrains Runtime releases](https://github.com/JetBrains/JetBrainsRuntime/releases), [JBR 11.0.15 build](https://github.com/JetBrains/JetBrainsRuntime/releases/tag/jbr11_0_15b2043.56), or [JetBrains JBR page](https://www.jetbrains.com/intellij/jbr/). JBR 11, 17, 21, and 25 were tested here.
- **DCEVM** — [DCEVM 11 builds](https://github.com/TravaOpenJDK/trava-jdk-11-dcevm/releases), [DCEVM 8 builds](https://github.com/TravaOpenJDK/trava-jdk-8-dcevm/releases), or [dcevm.github.io](https://dcevm.github.io/). DCEVM 8u282 and 11.0.15 were tested here.

### Select the JDK in OpenIDEA

The exact menu label varies slightly by OpenIDEA version:

1. **Project SDK:** `File › Project Structure › Project › SDK` (or `OpenIDEA › Settings › Project Structure`) and select the JBR/DCEVM home.
2. **Run configuration:** `Run › Edit Configurations`, select the same JDK in **JRE**, or set the `jre` / `command` field in the project's `.openidea/run.toml`.
3. **VM options:** for an Application, Spring Boot or JAR Application configuration running on JBR, OpenIDEA 0.1.50+ adds `-XX:+AllowEnhancedClassRedefinition` automatically from the plugin's `javaAgents.vmOptions` declaration. Add it manually for Maven/Gradle goals, JUnit, Tomcat, remote JVMs, DCEVM, or an older OpenIDEA. The flag is gated to JetBrains Runtime (`jdk = "jetbrains"`); a standard JDK rejects it.
4. If the project uses Maven, also select the same JDK under `Settings › Build, Execution, Deployment › Build Tools › Maven › Runner`.

### Unsupported-change warning

When the JVM refuses a structural change, the agent prints an English red warning in the application console:

```text
[hotreload] ERROR  Unsupported class change was not applied: <class and reason>
[hotreload] ERROR  Restart the application. For supported structural changes use JBR or DCEVM with -XX:+AllowEnhancedClassRedefinition.
```

## 1. Features

- **Hot Reload Run / Debug entries**: editor, editor tab, project tree and the Services context menu of a run configuration (0.1.54+), plus the `weigram_hotreload__run` / `weigram_hotreload__debug` MCP tools for external agents.
- **Method-body hot reload** on JDK 8–25, in both **Run** and **Debug** configurations.
- **Automatic enhanced redefinition flag** on OpenIDEA 0.1.50+ when an Application / Spring Boot / JAR Application runs on JBR; no manual VM-options edit for those configurations.
- **MyBatis / MyBatis-Plus mapper XML reload** through a custom namespace reloader. The HA MyBatis plugins are disabled so mapper XML is not parsed twice.
- **Spring bean / controller / AOP reprocessing** through HotSwapAgent's Spring plugin.
- **Add/remove methods and fields, add class annotations, add interfaces** on JetBrains Runtime or DCEVM with `-XX:+AllowEnhancedClassRedefinition`.
- **Automatic build on save**, with debounce and an option to return focus to the editor after the Build window opens.
- **No external HotSwapAgent jar** and no `-XX:HotswapAgent=external`.
- **No `--add-opens`** for the application: the agent opens the JDK packages it needs at runtime.
- **Fallback redefiner** when HotSwapAgent cannot start: method bodies and XML still work, but Spring reprocessing is unavailable.
- **Unsupported-change diagnostics**: an English red console warning with the restart / JBR guidance.

### What this adds beyond OpenIDEA's built-in HotSwap

OpenIDEA's built-in HotSwap is useful for quick method-body edits, but in a standard JDK debug session it does not cover:

- **Mapper XML / MyBatis state.** It does not reload mapper XML, clear a namespace, refresh `MappedStatement`s, or roll back a failed mapper parse.
- **Spring context reprocessing.** It does not reprocess Spring bean definitions, controllers, or AOP metadata after a class change.
- **Structural changes.** With a standard JDK it only replaces method bodies; it does not add/remove methods or fields, add annotations/interfaces, or handle JBR-enhanced changes.
- **Build loop for mapper saves.** It does not connect saving a mapper XML to a module build, a resource copy into `target/classes`, and an XML refresh.
- **MyBatis-Plus / proxy safety.** It does not coordinate with `MybatisConfiguration`, `MybatisMapperRegistry`, PageHelper, or Flowable proxy chains.
- **JBR diagnostics.** It does not check whether the selected JDK is JBR, whether the enhanced-redefinition flag is present, or explain why a structural change failed.

This plugin fills those gaps while leaving the IDE debugger usable. Built-in HotSwap behavior varies by OpenIDEA and JDK version; the list above is the set of gaps this integration is designed to cover.

Structural changes have JVM limits. The tested matrix is in [Test Status](#4-test-status); replacing a superclass is not supported by JBR 11/17/21/25, and replacing/removing interfaces works on JBR 21/25 but not JBR 11/17.

## 2. How It Works

1. **OpenIDEA injects the agent.** `plugin.toml` declares `[[contributes.javaAgents]]`; OpenIDEA adds `-javaagent:.../hotreload-agent.jar` to Application, Spring Boot, and JAR Application configurations, for Run and Debug.
2. **The agent starts the engines.** It opens JDK modules, registers the MyBatis transformer, patches HA's Spring XML resource listener, and starts HotSwapAgent 2.0.5 by calling `HotswapAgent.premain` directly.
3. **HotSwapAgent owns class reloading and Spring.** It handles class redefinition and the Spring bean/controller/AOP reprocessing. The plugin disables HA's `MyBatis`, `MyBatisPlus`, and `WatchResources` plugins.
4. **The plugin owns mapper XML.** A custom watcher detects changed mapper XML, clears the old namespace entries, reparses with MyBatis's `XMLMapperBuilder`, and rolls back on parse failure.
5. **Saving a file triggers the IDE build.** The plugin invokes `build.buildModule`; the agent watches `target/classes`, HotSwapAgent reloads changed classes, and the XML reloader refreshes mapper statements. The application PID does not change.
6. **Fallback.** If HotSwapAgent or the module opens fail, the plugin's `ClassRedefiner` still handles method bodies and XML; Spring reprocessing is skipped.

### Inside `hotswap-agent-2.0.5.jar`

The HotSwapAgent jar is not started as a second agent. `agent/package.py` unpacks it and merges it, together with ASM and the plugin's classes, into `agent/hotreload-agent.jar`; the merged jar replaces HA's manifest and default `hotswap-agent.properties`.

- **Bootstrap.** The plugin calls `HotswapAgent.premain(args, instrumentation)`. HA creates its `PluginManager` and `PluginRegistry`, loads `hotswap-agent.properties`, and initializes the enabled plugins.
- **Plugin discovery.** `PluginRegistry` scans HA plugins such as `Spring` and `SpringBoot`. Names passed through `disablePlugin` are skipped; this plugin disables `MyBatis`, `MyBatisPlus`, and `WatchResources`.
- **Watching.** With `autoHotswap=true`, `TreeWatcherNIO` watches class output directories. `HotswapperPlugin` receives changed `.class` files and forwards them to `PluginManager`.
- **Redefinition.** `PluginManager.hotswap` calls `Instrumentation.redefineClasses`. HA logs `RELOAD` on success and the JVM exception on failure. HA cannot exceed JVM limits: standard HotSpot accepts method-body changes; structural changes still need JBR and `-XX:+AllowEnhancedClassRedefinition`.
- **Framework reprocessing.** HA's Spring and Spring Boot plugins observe class/context changes and reprocess Spring bean definitions, controllers, and AOP metadata after class reload.
- **Configuration.** The plugin passes `autoHotswap=true`, `disablePlugin=MyBatis`, `disablePlugin=MyBatisPlus`, `disablePlugin=WatchResources`, and `LOGGER=info`. It does not use `-XX:HotswapAgent=external`.
- **License.** HA 2.0.5 is GPL-2.0 and is kept unmodified inside the merged jar; the plugin's own code and the HA jar are both distributed under GPL-2.0.

### MyBatis integration

#### Why HA's MyBatis plugin cannot provide namespace-level rollback or this plugin's MyBatis-Plus proxy compatibility

HA's MyBatis plugin is built around `ConfigurationProxy` / `SpringMybatisConfigurationProxy`. It patches `XMLConfigBuilder`, `XMLMapperBuilder`, `Configuration`, `MapperRegistry`, and `SqlSessionFactoryBean`, then refreshes a *configuration*, not a namespace. It has no per-namespace snapshot or transaction: if a parse leaves deferred statements/result maps behind, there is no API to restore the previous namespace and its pending parser state. That is exactly the rollback guarantee this plugin needs.

HA also ships a separate MyBatis-Plus plugin, but it uses `ConfigurationPlusProxy` and patches `MybatisConfiguration`, `MybatisXMLMapperBuilder`, `MybatisSqlSessionFactoryBean`, and `TableInfoHelper`. That adds another proxy/registration layer; it is not the no-proxy behavior this plugin guarantees. The HA plugin may be usable on its own, but it cannot preserve both this plugin's registry and the application's existing MyBatis-Plus / PageHelper / Flowable proxy chain.

#### How this plugin handles MyBatis

1. **Discover the real Configuration.** `MyBatisConfigTransformer` uses ASM to inject one call at the top of `addMappedStatement` in both `org.apache.ibatis.session.Configuration` and MyBatis-Plus's `MybatisConfiguration`. The call registers `this` in `MyBatisConfigRegistry`, a list of weak references. The transformer does not touch `MapperRegistry`, `MapperProxyFactory`, mapper interfaces, or interceptors.
2. **Find the owner of the changed XML.** `MyBatisXmlReloader` reads the namespace, then looks at the `loadedResources` of each live configuration and its own recorded resource ownership. It reloads only the configuration(s) that actually loaded that resource; a same-namespace configuration with a different file is left alone.
3. **Reload one namespace as a transaction.** For each target it snapshots the namespace entries in `mappedStatements`, `resultMaps`, `parameterMaps`, `keyGenerators`, `sqlFragments`, and the namespace cache, removes the old entries and the loaded resource, then reparses with `XMLMapperBuilder`.
4. **Validate deferred work before committing.** It calls MyBatis's pending parsers and checks `incompleteStatements` / `incompleteResultMaps` / `incompleteCacheRefs` for the namespace. If anything is unresolved, the parsed result is rejected.
5. **Rollback or accept.** On failure it restores the snapshotted maps and cache, drops the failed namespace's pending parser entries, and unloads the resource, so the old statement keeps working and a corrected file can be retried. On success it keeps the new entries and records the resource owner.
6. **Keep the proxy chain intact.** The plugin never creates a mapper proxy and never wraps `Configuration`; MyBatis-Plus, PageHelper, and Flowable keep the proxy/interceptor chain they built.

#### What happens if both are enabled

- **Two transformers on the same classes.** HA's Javassist transformers add proxy/refresh hooks to `Configuration`, `XMLMapperBuilder`, `MapperRegistry`, and related classes while this plugin's ASM transformer injects `addMappedStatement` registration. The resulting bytecode and initialization order are no longer deterministic.
- **Two owners for one namespace.** Both paths parse the same mapper XML and add statements. A typical failure is `Mapped Statements collection already contains value for ...`, duplicate `resultMap`/`sqlFragment`, or a half-updated namespace.
- **The registry points at the wrong object.** HA's `ConfigurationProxy` can replace the `Configuration` used by the application; `MyBatisConfigRegistry` and the reloader still hold the original object. A reload can report success while the application queries the proxy, or vice versa.
- **Proxy chains get wrapped twice.** HA's MyBatis-Plus `ConfigurationPlusProxy` / `SpringMybatisConfigurationProxy` is layered on MyBatis-Plus's `MybatisConfiguration` and the existing mapper proxies. PageHelper or Flowable interceptors can end up duplicated, bypassed, or attached to the wrong configuration.
- **Rollback is no longer coordinated.** If HA's parser fails after this plugin has started, or this plugin rolls back while HA keeps its new state, the two paths disagree. The failed namespace can be left in the half-broken state issue #1 describes.

For these reasons the agent starts HA with:

```text
disablePlugin=MyBatis
disablePlugin=MyBatisPlus
disablePlugin=WatchResources
```

HA class redefinition and the Spring plugin remain enabled. If the custom XML reloader and registry were removed, HA's MyBatis plugin could be used on its own — that is a different integration, not a configuration toggle for this one.

```text
save file
   |
   v
OpenIDEA build.buildModule
   |
   v
target/classes changed
   |
   v
HA TreeWatcherNIO -> HotswapperPlugin -> PluginManager
   |
   v
Instrumentation.redefineClasses
   |
   v
HA Spring plugin reprocesses beans/controllers/AOP
```

## 3. Configuration

### Install

Install from the OpenIDEA marketplace, or use:

```text
Settings › Plugins › Install Plugin from Package File…
```

### Capabilities

| Capability     | Risk             | Why it is needed                                                                                  |
| -------------- | ---------------- | ------------------------------------------------------------------------------------------------- |
| `java.agent`   | high             | Runs the agent inside the application JVM; on OpenIDEA 0.1.50+ it also contributes the enhanced-redefinition flag for JBR. The jar hash is recorded when granted. |
| `ide.commands` | high             | Calls the IDE build action and, after automatic builds, returns focus to the editor.              |
| `process:mvn`  | optional, high   | Manual Maven fallback when `buildBackend = maven`. Automatic builds use the IDE build.            |
| `clipboard`    | optional, medium | Used by **Copy Enhanced VM Options**.                                                             |
| `events`       | low              | Watches saved files and receives `java-classes-redefined` (API 1.23) from the IDE debugger.        |
| `project.read` | low              | Reads project build and Java configuration.                                                       |
| `project.write` | optional, high  | Writes `.openidea/.hotreload-debug-reload` (and only that file) so the agent can register Spring classes compiled during a Debug session. Without it the reload still works; only new beans are skipped. |

There is no network capability and no telemetry.

### Settings

| Setting                         | Default                  | Description                                                                                                  |
| ------------------------------- | ------------------------ | ------------------------------------------------------------------------------------------------------------ |
| Auto compile on save            | on                       | Save a Java/Mapper XML file and trigger the IDE build. Manual commands still work when off.                  |
| Build on XML save               | on                       | Mapper XML must be copied to `target/classes` before the agent can see it.                                   |
| Build backend                   | `ide`                    | `ide` uses `build.buildModule`. `maven` affects only manual commands; automatic builds stay on the IDE path. |
| Maven compile arguments         | `-q -DskipTests compile` | Used by manual Maven builds.                                                                                 |
| Auto-compile debounce (ms)      | `1200`                   | Coalesces consecutive saves into one build.                                                                  |
| Refocus editor after auto build | on                       | The Build window still opens, but focus returns to the editor.                                               |
| Notifications                   | on                       | Errors and missing grants. Normal reload logs stay in the application Run console.                           |

### Structural changes

Structural changes require **JetBrains Runtime (JBR)** and this VM option:

```text
-XX:+AllowEnhancedClassRedefinition
```

For Application, Spring Boot and JAR Application configurations, OpenIDEA 0.1.50+ adds the flag automatically; the plugin declares it next to its Java agent. The IDE keeps the user's own VM options and de-duplicates the flag.

The IDE decides whether the flag applies from the JDK the launch really starts: from OpenIDEA 0.1.53 it resolves a bare `command` such as `java` through `PATH` / `JAVA_HOME` and reads `release` next to `bin/java`, so a generated configuration whose command is `java` still gets the flag when that java is JBR ([#5860](https://github.com/l0ng-ai/openidea/pull/5860)). On 0.1.50–0.1.51 the same configuration was skipped with `JVM options of plugin … were not added: they require a … JDK`; there, set the configuration's `command` to the absolute `/…/jbr-17/Contents/Home/bin/java`, or keep the flag in its VM options. `Hot Reload: Diagnose` names the configurations that still run a bare command. For Maven/Gradle goals, JUnit, Tomcat, remote JVMs, DCEVM, or older OpenIDEA versions, put it in the run configuration's **VM options** yourself, or in:

```text
Edit Configurations → Edit configuration templates → Application / Spring Boot → VM options
```

The plugin **does not choose or download JBR** and does not change the run configuration's JRE. Select JBR as the project/run JDK yourself. A standard JDK rejects the option with `Unrecognized VM option`; the automatic declaration is skipped outside JetBrains Runtime, so the agent still loads there.

### Commands

| Command                                | Shortcut         | Purpose                                                              |
| -------------------------------------- | ---------------- | -------------------------------------------------------------------- |
| `Hot Reload: Run Current File`         | —                | Start the executor for the open file's run configuration.          |
| `Hot Reload: Debug Current File`       | —                | Same, with the debugger.                                            |
| `Hot Reload: Run`                      | —                | Start the executor for the configuration picked in Services.       |
| `Hot Reload: Debug`                    | —                | Same, with the debugger.                                            |
| `Hot Reload: Compile & Reload`         | ⌘⌥R / Ctrl+Alt+R | Compile the current module immediately.                              |
| `Hot Reload: Diagnose`                 | —                | Show grants, JDK, output directories, VM options, and log guidance.  |
| `Hot Reload: Copy Enhanced VM Options` | —                | Copy `-XX:+AllowEnhancedClassRedefinition`.                          |

The editor, editor-tab, and project-tree context menus contain only **Run** and **Debug**.

### Run / Debug with Hot Reload

The plugin adds its own entries next to the IDE's Run and Debug:

- **Hot Reload: Run Current File** / **Debug Current File** in the editor, editor tab and project tree — starts the executor for that file's saved configuration. A class that auto-detection missed needs its configuration saved first: run it once from the gutter, then **Save '<name>' Configuration** in the run configuration selector (or create an **Application** configuration in **Edit Configurations…** and pick the main class). After that it is in `.openidea/run.toml` and this entry finds it; the Services entry works either way.
- **Hot Reload: Run** / **Hot Reload: Debug** in the **Services** context menu of a run configuration (Spring Boot, Application, JAR Application) — starts the executor for the configuration you picked.

The agent is bound to the executor (`executor = "Hot Reload"`), so **the IDE's own Run and Debug carry no agent and no VM options from this plugin**: only these entries do. A plugin command passes text, which the executor action accepts as a configuration id (or as the Services argument it was given) — OpenIDEA **0.1.55** added that; `services.context` itself needs 0.1.54.

### MCP tools

OpenIDEA's built-in MCP server also lists the plugin's two tools, so an external agent can start the instrumented JVM without a click:

| Tool | Arguments | Same as |
| --- | --- | --- |
| `weigram_hotreload__run` | `configurationId` or `configurationName` from `.openidea/run.toml`, or the `filePath` of a main class whose configuration was saved (`line` optional) | `Hot Reload: Run Current File` / `Hot Reload: Run` |
| `weigram_hotreload__debug` | same | `Hot Reload: Debug Current File` / `Hot Reload: Debug` |

Both are `destructive`, so OpenIDEA asks the user to confirm each call (or skips the prompt when `mcpServer.runWithoutConfirmation` is on), and Restricted Mode hides them. Starting a run from a tool needs OpenIDEA **0.1.63+**, which carries openidea#8549 / PR #13042: the confirmed tool call may run this plugin's own executor. An older IDE refuses it with `invalid: can only ask the user from a command or event`; the plugin answers with the version it needs. They start the same executor as the menus, so the JVM carries the agent and `-XX:+AllowEnhancedClassRedefinition`; the result names the configuration it started (`started`, `configurationId`, `configurationName`, `mainClass`, `module`). They do not return a run id — the executor action's result is not exposed to plugins — so follow the process in the Run/Debug tool window. Program arguments, VM options and the JDK come from the saved configuration; the tools do not override them. A class whose configuration was never saved cannot be started this way; save it once from the gutter first.

### Debugging and breakpoints

While a Java debug session is running, the agent leaves **class** redefinition to the IDE's debugger: `java-debug` redefines the classes itself, which keeps the breakpoints of the reloaded class alive. Enable **Settings › Debugger › HotSwap › Reload classes after compilation = Always** (the default is *Ask*), or run **Reload Changed Classes** yourself; the plugin's build on save is what triggers it. Mapper XML still reloads through this plugin.

On OpenIDEA **0.1.60+ (plugin API 1.23)** a new `@Service` no longer needs `-Dhotreload.reloadInDebug=true`. The IDE now emits `java-classes-redefined` after its own reload; the plugin writes the classes, session and config id to `.openidea/.hotreload-debug-reload`, and the agent's poller (`DebugReload`) hands the `.class` files compiled in the last two minutes to HotSwapAgent's component scanner on its scheduler thread. Nothing is redefined a second time, so breakpoints stay valid, and a class java-debug could not redefine (it was never loaded) still gets its bean definition. This needs the optional `project.write` grant; without it the plugin logs one warning and the reload behaves as before. Because the request is a file in the project, any debug JVM of the project may react to it; the poller starts only for a JVM that has HotSwapAgent, is debugging, and is not in `reloadInDebug` mode.

To hand class redefinition back to the agent during debugging, start with `-Dhotreload.reloadInDebug=true` (or `HOTRELOAD_RELOAD_IN_DEBUG=1`): classes reload even in Debug, but a reloaded class's breakpoints must be toggled off and on again.

Measured with `test/springboot-hotswap.sh` (Run mode): a new `@Service` appears in the bean definitions, and a class that `Greeter` starts to `new` is loaded and returns its value — one process. Under 1.6.0 and earlier, in Debug mode the same change was not applied by default (`state=v1`) and required `-Dhotreload.reloadInDebug=true` (`state=extra`); the 1.7.0 pathway above is not yet covered by an automated Debug test.

### After rebuilding the plugin

The agent jar's `Implementation-Version` comes from `agent/VERSION`, not from the plugin version, so a plugin-only release keeps the same jar bytes and the `java.agent` approval stays valid; bump `agent/VERSION` only when the agent code changes.

The IDE pins an approved `java.agent` to the agent jar's SHA-256. Rebuilding with another `javac` changes that hash (measured: JBR 17's javac and JBR 25's javac produce different jars from the same sources), so the IDE then leaves the agent out of every launch — its own Run/Debug included — with `The Java agent of plugin … was not applied` in the console. Approve `java.agent` again in **Settings › Plugins › Hot Reload**, then restart the application. `build.sh` prints the jar's SHA-256 before packaging so two builds can be compared.

### Notes

A Spring reprocess re-runs `BeanDefinitionRegistryPostProcessor`s, and mybatis-spring's `MapperScannerConfigurer` cannot run a second time. HotSwapAgent logs that as an error with a stack trace; the agent replaces it with one line ("MapperScannerConfigurer 不能在重载时重跑…"). The scanner's own two `WARN` lines (`No MyBatis mapper was found`, `Bean already defined with the same name`) still come from the web application's separate logback context and can appear a couple of times per reload; they are harmless.

`Hot Reload: Diagnose` lists the classes of the last reload. The agent records them in `.openidea/.hotreload-last-reload.json` (safe to gitignore); a reload done by the IDE's debugger (java-debug) is recorded too, because every redefinition passes through the agent's transformer. The Debug request file `.openidea/.hotreload-debug-reload` is written by the plugin and read by the agent; it is a runtime artifact and also safe to gitignore.

- Do **not** add a second external `hotswap-agent-2.0.5.jar` or `-XX:HotswapAgent=external`.
- Do **not** add `--add-opens` for the application; the agent opens the required JDK packages.
- If the project uses Maven resource filtering (`@nacos.*@`), run `mvn process-resources` once so `target/classes/application.yml` contains resolved values.
- Spring XML bean definitions are not hot-reloaded; Java Config / Spring Boot configuration is the supported path.

## 4. Test Status

The per-operation tables below are the authoritative capability results. `test/jdk-matrix.sh` still runs the e2e, multi-module, MyBatis-Plus XML and structure tests per JDK, but it no longer rewrites README.

### Per-operation capability

Each case starts a fresh JVM. Method body and Mapper XML do not use `-XX`; structural JBR cases use `-XX:+AllowEnhancedClassRedefinition`.

### Which operations need `-XX:+AllowEnhancedClassRedefinition`?

| Operation | Needs the flag? |
| --- | --- |
| Method body | No |
| Mapper XML | No |
| Add/remove class annotation | No |
| Add/remove method or field | Yes — JBR/DCEVM only |
| Add interface | Yes — JBR/DCEVM only |
| Remove/replace interface | Yes — only JBR 21/25; still fails on JBR 11/17 and DCEVM |
| Change method signature | Yes — JBR/DCEVM only |
| Replace superclass | Yes, but still fails; restart the application |

Only JBR and DCEVM accept the flag; a standard JDK rejects it at startup. The flag is not needed for method bodies, Mapper XML, or adding/removing class annotations.

#### Standard JDK

| Operation | JDK 8 | JDK 11 | JDK 17 | JDK 21 | JDK 25 |
| --- | --- | --- | --- | --- | --- |
| Method body | ✅ | ✅ | ✅ | ✅ | ✅ |
| Mapper XML | ✅ | ✅ | ✅ | ✅ | ✅ |
| Add method | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses |
| Remove method | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses |
| Add field | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses |
| Remove field | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses |
| Add class annotation | ✅ | ✅ | ✅ | ✅ | ✅ |
| Remove class annotation | ✅ | ✅ | ✅ | ✅ | ✅ |
| Add interface | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change |
| Remove interface | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change |
| Replace interface | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change | ❌ hierarchy change |
| Replace superclass | ❌ hierarchy change* | ❌ hierarchy change* | ❌ hierarchy change* | ❌ hierarchy change* | ❌ hierarchy change* |
| Change method signature | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses | ❌ JVM refuses |

#### JBR

| Operation | JBR 11 | JBR 17 | JBR 21 | JBR 25 |
| --- | --- | --- | --- | --- |
| Method body | ✅ | ✅ | ✅ | ✅ |
| Mapper XML | ✅ | ✅ | ✅ | ✅ |
| Add method | ✅ | ✅ | ✅ | ✅ |
| Remove method | ✅ | ✅ | ✅ | ✅ |
| Add field | ✅ | ✅ | ✅ | ✅ |
| Remove field | ✅ | ✅ | ✅ | ✅ |
| Add class annotation | ✅ | ✅ | ✅ | ✅ |
| Remove class annotation | ✅ | ✅ | ✅ | ✅ |
| Add interface | ✅ | ✅ | ✅ | ✅ |
| Remove interface | ❌ hierarchy change | ❌ hierarchy change | ✅ | ✅ |
| Replace interface | ❌ hierarchy change | ❌ hierarchy change | ✅ | ✅ |
| Replace superclass | ❌ hierarchy change* | ❌ hierarchy change* | ❌ hierarchy change* | ❌ hierarchy change* |
| Change method signature | ✅ | ✅ | ✅ | ✅ |

JBR 11 here is `JBR-11.0.15.10-2043.56-dcevm`; it is a DCEVM build and matches JBR 17. Removing/replacing interfaces still fails on 11 and 17; JBR 21/25 support it.

#### DCEVM

| Operation | DCEVM 8u282 | DCEVM 11.0.15+1 |
| --- | --- | --- |
| Method body | ✅ | ✅ |
| Mapper XML | ✅ | ✅ |
| Add method | ✅ | ✅ |
| Remove method | ✅ | ✅ |
| Add field | ✅ | ✅ |
| Remove field | ✅ | ✅ |
| Add class annotation | ✅ | ✅ |
| Remove class annotation | ✅ | ✅ |
| Add interface | ✅ | ✅ |
| Remove interface | ❌ hierarchy change | ❌ hierarchy change |
| Replace interface | ❌ hierarchy change | ❌ hierarchy change |
| Replace superclass | ❌ hierarchy change* | ❌ hierarchy change* |
| Change method signature | ✅ | ✅ |

DCEVM 8u282 and 11.0.15+1 are macOS x86_64 builds; they were run on Apple Silicon through Rosetta. Their structural behavior matches JBR 17: add/remove methods and fields, annotations, add interfaces, and method-signature changes pass; removing/replacing interfaces and replacing a superclass fail.

\* Replacing a superclass is a class-hierarchy change. Standard JDK, JBR, and DCEVM hot reload cannot apply it; JRebel does not reload it either. Restart the application.

### Test cases

| Script | Coverage | Requirements |
| --- | --- | --- |
| `test/e2e.sh` | Plain MyBatis mapper XML reload and method-body redefinition | JDK 8+ |
| `test/multimodule.sh` | A→B Maven reactor: both output directories watched; recompiling B alone updates A, then A itself is redefined; one process | JDK 8+, Maven |
| `test/mybatis-plus-xml.sh` | MyBatis-Plus `selectList` survives a resultMap-only XML reload; the XML statement then reloads `XML1` → `XML2` | JDK 8+, Maven |
| `test/springboot-hotswap.sh` | Spring Boot + MyBatis-Plus in one app: injected `selectList`, mapper XML `XML1`→`XML2`, `@Value` field reload, `@ConfigurationProperties` rebinding, a new `@Service`, a new class used by an existing class, and the obsolete-frame warning — one process (run by `jdk-matrix.sh` on JDK 17+). `@Value` fields are written back by the agent from the changed `application.properties` (yml is not covered); the `@ConfigurationProperties` rebind and the new-bean scan go through HotSwapAgent's Spring plugin and report `INFO` instead of failing on a JVM where it does not apply. | JDK 17+, Maven |
| `test/structure.sh` | Structural-change matrix in isolated JVMs | JBR; the script adds `-XX:+AllowEnhancedClassRedefinition` |
| `test/reloader-regression.sh` | Deferred mapper XML error rollback, per-`Configuration` targeting, injected BaseMapper statement preservation | JDK 8+ |
| `test/capability.sh` | Per-operation probe, one fresh JVM per case | JDK, JBR, or DCEVM |
| `test/jdk-matrix.sh` | Runs e2e, multi-module, MyBatis-Plus and structure per installed JDK | Discovered JDKs |

Test commands:

```bash
./test/e2e.sh

# A depends on B; recompiling B only must update A's behavior
./test/multimodule.sh

# MyBatis-Plus: XML reload must not delete injected BaseMapper statements
./test/mybatis-plus-xml.sh

JAVA=/path/to/jbr/bin/java ./test/structure.sh

# deferred XML error rollback + per-Configuration targeting
./test/reloader-regression.sh

# per-operation probe; use a JDK, JBR, or DCEVM
JAVA=/path/to/jdk/bin/java ./test/capability.sh
JAVA=/path/to/dcevm/bin/java ./test/capability.sh

JBR_MATRIX_DIR=/path/to/jbr ./test/jdk-matrix.sh
```

Every script is self-contained and needs no IDE. `test/jdk-matrix.sh` runs the first, second and third rows plus the structural matrix for each discovered JDK.

### Direct OpenIDEA test

OpenIDEA 0.1.48 was tested with the linked plugin, a JBR 17 run configuration, and:

```text
-XX:+AllowEnhancedClassRedefinition
```

The Run console command contained `-javaagent:.../hotreload-agent.jar`, confirming `javaAgents` injection. Method-body changes, adding methods/fields/annotations, and adding an interface worked through IDE auto-build. Removing/replacing interfaces and replacing a superclass failed with `attempted to change superclass or interfaces`; after a failed hierarchy change, the application must be restarted before further structural changes are reliable.

## 5. TODO / known gaps

Grouped by what can move them forward. Checked items are dropped from here once fixed.

### Needs upstream (issues filed)

- [x] **Framework refresh inside a Debug session** — plugin API 1.23 / OpenIDEA 0.1.60 added the `java-classes-redefined` event; the plugin subscribes and 1.7.0 registers the newly compiled Spring classes through the agent without redefining anything, so breakpoints stay valid. [#9193](https://github.com/l0ng-ai/openidea/issues/9193)
- [ ] **`notLoaded` classes are ignored by the IDE** — `java-debug` returns the new classes it could not redefine, `src/features/debugger/hotswap.ts` still reads only `changedClasses` (checked at v0.1.62), so a breakpoint in a brand-new class can stay unverified until the class is loaded. The plugin's `java-classes-redefined` handler only sees `classes`, not `notLoaded`; the class file scan is the workaround. Same issue.
- [ ] **Services menu duplication** — the IDE's own `Run '…' with Hot Reload` entries and this plugin's `Hot Reload: Run/Debug` entries both appear; no API to hide either.
- [ ] **No agent on Maven/Gradle goal, JUnit, Tomcat, remote/container run targets** — `[[contributes.javaAgents]]` only covers Application / Spring Boot / JAR Application on a local machine.
- [x] **An MCP tool could not start the plugin's executor** — openidea#8549 / PR #13042: since 0.1.63 a confirmed `destructive` tool may run this plugin's own `pluginExecutor.<id>.run|.debug`, so `weigram_hotreload__run` / `__debug` are declared again (1.11.0). Still open: the tool result is not a run id, the confirmation shows the tool description rather than its arguments, before-launch tasks count towards the 5-second tool budget, and a launch the IDE refuses still answers success.

### JVM limits (cannot be fixed here)

- [ ] **Replace superclass** — every JVM refuses it; restart. Reported as a restart-only limitation.
- [ ] **Remove / replace interface** — works only on JBR 21/25; JBR 11/17 and DCEVM refuse the hierarchy change.
- [ ] **Obsolete frames** — methods already on the stack keep running the old bytecode; a long request does not see the change. The agent now warns when that happens, but only a restart resets the frame.
- [ ] **Static initializers do not run again** after a reload.

### Plugin-side work

- [ ] **Gutter temporary configurations** — `.run/*.run.xml` and `.idea/runConfigurations` are imported by the IDE and saved, so the editor entry works for them; a configuration created by a single gutter run stays temporary and has no id the plugin can start. Needs an IDE API to run the active temporary configuration.
- [ ] **Mapper scanner warnings on a reload** — the two `ClassPathMapperScanner` WARN lines still appear (the webapp classloader has its own logback context, so a level change from the agent does not reach it). The error stack trace is already filtered.
- [ ] **`@Value` from `application.yml`** — only `.properties` is re-read and re-injected; a yml change relies on HA's property reload, which does not rebind fields on every JVM.
- [ ] **Spring XML (`applicationContext.xml`)** is deliberately not hot-reloaded (HA's resource listener is off so mapper XML is not parsed as bean definitions); keep it documented as restart-only.

### Dependencies to follow

- [ ] **HotSwapAgent updates** — bundled `agent/lib/hotswap-agent-2.0.5.jar` is the latest release (2026-11-10). When 2.0.6 ships, bump the jar, rerun `test/jdk-matrix.sh` + `test/springboot-hotswap.sh`, and check upstream's then-released work: static-initializer reinitialization (`Report and reinitialize changed static fields of a redefined class`, `Remember digests of the static initializers of classes`), new-class scanning for bean-definition scanners (`Offer a new class to every scanner of its base package`), and the MyBatis mapper-XML reloads. The first two would close the "static initializers" and part of the "new bean" items above. On the bundled 2.0.5 the new-bean scan and the property rebind are JVM-dependent (the Spring Boot fixture reports `INFO` for them on JDK 21/25 and JBR 25); the 1.7.0 Debug path bypasses that by scheduling `ClassPathBeanRefreshCommand` itself.

### Test coverage to add

- [ ] An end-to-end debug test: breakpoint + reload, asserting the breakpoint still hits (needs driving the IDE, not just the agent).

## 6. Build and License

```bash
./build.sh
openidea-plugin check
```

Builds require Rust with the `wasm32-wasip2` target, `openidea-plugin` from OpenIDEA 0.1.50+ (Plugin API 1.14), JDK 9+ for the agent, and Python 3.

License: GPL-2.0-only. Bundled [HotSwapAgent 2.0.5](https://github.com/HotswapProjects/HotswapAgent) is GPL-2.0; ASM 9.8 is BSD-3-Clause; the Wasm is built with the Apache-2.0 OpenIDEA plugin SDK. See `LICENSE`, `NOTICE` and `agent/lib/README.md`.
