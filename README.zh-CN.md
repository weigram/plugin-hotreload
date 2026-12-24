[English](README.md) | 简体中文


# Hot Reload — OpenIDEA 的 Java / MyBatis XML 热加载

改完 Java 或 MyBatis Mapper XML 保存，**自动编译 + 原地热更新**，应用不用重启。
插件把 agent 通过 OpenIDEA 的 `[[contributes.javaAgents]]` 注入 IDE 自带的
Application / Spring Boot / JAR Application 运行配置，Run 和 Debug 都生效。使用 JBR 时
OpenIDEA 0.1.50+ 会自动加结构热更需要的 VM option，不需要手动改；也不需要在项目里加任何依赖。实现思路参考了
[HotSwapHelper](https://github.com/gejun123456/HotSwapHelper) 项目。

插件 ID：`weigram.hotreload`（社区市场 publisher `weigram`）。

需要 **OpenIDEA 0.1.62**（Plugin API 1.25）。

agent 的内核是 **HotSwapAgent 2.0.5**：类重定义、Spring bean/controller/AOP 重处理都由它负责；
Mapper XML 由本插件的自研 reloader 负责（HA 的 MyBatis/MyBatis-Plus 插件被禁用，避免重复解析和代理冲突）。
HA 通过 `HotswapAgent.premain` 直接启动，**不使用** `-XX:HotswapAgent=external`；JDK 模块 opens
由 agent 运行时调用 `Instrumentation.redefineModule` 完成，**不需要 `--add-opens`**。
方法体和 XML 在 JDK 8–25 上不需要任何 `-XX`；「增删方法/字段、增加接口、类注解」需要 JBR 的
`-XX:+AllowEnhancedClassRedefinition`（JBR 11 / 17 实测通过）。**删除/替换接口在 JBR 11 / 17 上仍会报
`attempted to change superclass or interfaces`；JBR 21/25 已支持；替换父类仍需要重启。**

## 推荐 JDK：JBR 或 DCEVM

方法体、Mapper XML、类注解增删用标准 JDK 就够。需要结构热更时，推荐使用 **JetBrains Runtime（JBR）** 或 **DCEVM**：增删方法/字段、增加接口、修改方法签名。

| 修改         | 标准 JDK | JBR / DCEVM |
| ---------- | ------ | ----------- |
| 方法体        | ✅      | ✅           |
| Mapper XML | ✅      | ✅           |
| 增加/删除类注解   | ✅      | ✅           |
| 增加/删除方法/字段 | ❌      | ✅           |
| 增加接口       | ❌      | ✅           |
| 删除/替换接口    | ❌      | 仅 JBR 21/25 |
| 替换父类       | ❌      | ❌（需重启）      |
| 修改方法签名     | ❌      | ✅           |

### 下载

- **JBR**：[JetBrains Runtime releases](https://github.com/JetBrains/JetBrainsRuntime/releases)、[JBR 11.0.15 构建](https://github.com/JetBrains/JetBrainsRuntime/releases/tag/jbr11_0_15b2043.56) 或 [JetBrains JBR 页面](https://www.jetbrains.com/intellij/jbr/)。本次测试了 JBR 11 / 17 / 21 / 25。
- **DCEVM**：[DCEVM 11 构建](https://github.com/TravaOpenJDK/trava-jdk-11-dcevm/releases)、[DCEVM 8 构建](https://github.com/TravaOpenJDK/trava-jdk-8-dcevm/releases) 或 [dcevm.github.io](https://dcevm.github.io/)。本次测试了 DCEVM 8u282 / 11.0.15。

### 在 OpenIDEA 中更换 JDK

不同 OpenIDEA 版本的菜单文字可能略有差异：

1. **项目 SDK**：`File › Project Structure › Project › SDK`（或 `OpenIDEA › Settings › Project Structure`），选择 JBR/DCEVM 的 Home。
2. **运行配置**：`Run › Edit Configurations`，在 **JRE** 里选择同一个 JDK；也可以直接改项目 `.openidea/run.toml` 里的 `jre` / `command`。
3. **VM options**：Application / Spring Boot / JAR Application 配置由 OpenIDEA 0.1.50+ 根据插件的 `javaAgents.vmOptions` 自动加 `-XX:+AllowEnhancedClassRedefinition`。

   从 OpenIDEA **0.1.53** 起，IDE 按启动时真正使用的 JDK 判断：裸 `command`（如 `java`）会先经 `PATH` / `JAVA_HOME` 解析出实际 java，再读 `bin/java` 旁的 `release`，所以自动生成的配置也能拿到参数（[#5860](https://github.com/l0ng-ai/openidea/pull/5860)）。0.1.50–0.1.51 不解析裸命令，会提示 `JVM options of plugin … were not added: they require a … JDK`；那种版本要把 `command` 写成 JBR 的绝对路径（`/…/jbr-17/Contents/Home/bin/java`），或先手动保留该 VM option。`Hot Reload: Diagnose` 会列出仍在用裸命令的配置。Maven/Gradle goal、JUnit、Tomcat、远程 JVM、DCEVM 或旧版 OpenIDEA 仍需手动加。该参数只对 JetBrains Runtime 生效（`jdk = "jetbrains"`）；标准 JDK 会直接报错。
4. 如果项目用 Maven，在 `Settings › Build, Execution, Deployment › Build Tools › Maven › Runner` 里也选同一个 JDK。

### 不支持热更时的提示

JVM 拒绝结构变更时，agent 会在应用控制台打印英文红色提示：

```text
[hotreload] ERROR  Unsupported class change was not applied: <class and reason>
[hotreload] ERROR  Restart the application. For supported structural changes use JBR or DCEVM with -XX:+AllowEnhancedClassRedefinition.
```

## 特性

- **保存即热更**：保存 Java 文件或 MyBatis Mapper XML 后自动触发 IDE 构建，agent 在运行中的 JVM 里重定义类或刷新 Mapper 语句；Run 和 Debug 都生效，应用不重启。
- **JDK 8–25**：方法体和 Mapper XML 在 JDK 8 / 11 / 17 / 21 / 25 上可用，不需要额外 VM 参数。
- **Spring 支持**：HotSwapAgent 2.0.5 负责类重定义和 Spring bean / controller / AOP 的 reprocess。
- **Hot Reload Run / Debug 入口**：编辑器、编辑器标签、项目树，以及 Services 里运行配置的右键菜单（0.1.54+）；外部 agent 还可用 `weigram_hotreload__run` / `weigram_hotreload__debug` 两个 MCP 工具。
- **自动增强参数**：OpenIDEA 0.1.50+ 在 Application / Spring Boot / JAR Application 跑在 JBR 上时，自动带上 `-XX:+AllowEnhancedClassRedefinition`，不需要手改 VM options。
- **MyBatis / MyBatis-Plus**：自研 XML reloader 按 namespace 清旧语句、重新解析，失败回滚；不修改 Mapper 代理链，只给 `Configuration.addMappedStatement` 注入注册调用，兼容现有 MyBatis-Plus、PageHelper、Flowable 代理。
- **结构热更**：JBR / DCEVM + `-XX:+AllowEnhancedClassRedefinition` 下支持增删方法/字段、增加类注解、增加接口；JBR 21/25 还支持删除/替换接口。替换父类仍不支持，需要重启。
- **无额外 agent**：不需要外部 `hotswap-agent-2.0.5.jar`，不需要 `-XX:HotswapAgent=external`，也不需要 `--add-opens`。
- **IDE 集成**：`javaAgents` 自动覆盖 Application / Spring Boot / JAR Application；保留 Run/Debug 右键；自动编译带防抖，构建后焦点回到编辑器。
- **诊断与兜底**：内置授权/项目 JDK/输出目录诊断、复制增强 VM 参数；HA 启动失败时回退自研 `ClassRedefiner`，方法体和 XML 仍可用。
- **不支持热更提示**：控制台英文红色提示，附带重启 / JBR 参数说明。

### 相比 OpenIDEA 自带热更新的补充

OpenIDEA 自带 HotSwap 适合 Debug 下快速改方法体，但在标准 JDK 下它不覆盖：

- **Mapper XML / MyBatis 状态**：不会刷新 mapper XML、清 namespace、更新 `MappedStatement`，也没有解析失败回滚。
- **Spring 上下文 reprocess**：不会在类变化后 reprocess Spring bean、controller、AOP 元数据。
- **结构变更**：标准 JDK 只能替换方法体；不会增删方法/字段、增加注解/接口，也没有 JBR 增强重定义的配合。
- **Mapper 保存后的构建链路**：不会在保存 mapper XML 后触发模块构建、复制资源到 `target/classes` 并刷新 XML。
- **MyBatis-Plus / 代理安全**：不会协调 `MybatisConfiguration`、`MybatisMapperRegistry`、PageHelper、Flowable 的代理链。
- **JBR 诊断**：不会检查当前 JDK 是不是 JBR、增强参数有没有加，也不会解释结构变更为什么失败。

插件补齐这些缺口，同时保留 IDE 自带调试器。不同 OpenIDEA / JDK 版本的自带 HotSwap 行为可能不同，上面列的是本插件专门覆盖的缺口。

## 组成

```text
plugin-hotreload/
├── plugin.toml                 清单：commands / javaAgents / settings / statusBar
├── settings.schema.json        设置页
├── src/lib.rs                  wasm 组件：保存监听、触发构建、诊断
├── agent/
│   ├── src/…                   自研 agent + HA 集成（Java 8 字节码）
│   ├── lib/asm-9.8.jar         ASM（BSD-3）
│   ├── lib/hotswap-agent-2.0.5.jar  HA 内核（GPL-2.0）
│   └── hotreload-agent.jar     合并后的构建产物，被 javaAgents 注入
├── dist/plugin.wasm            Rust → wasm32-wasip2 构建产物
└── build.sh                    一键构建 + openidea-plugin check
```

agent 做三件事：

1. **启动 HA 内核**：`HotswapAgent.premain("autoHotswap=true,...")`，由 HA 的
   `Hotswapper` 监听 classpath 上的 `.class`，`Spring`/`SpringBoot` 插件 reprocess
   bean、controller、AOP。HA 的 `MyBatis`、`MyBatis-Plus`、`WatchResources` 插件被禁用。
2. **打开 JDK 模块**：Java 9+ 上 `Instrumentation.redefineModule` 打开
   `java.lang`、`java.lang.reflect`、`java.beans` 等包，替代 `--add-opens`。失败时退回
   自研 `ClassRedefiner`（方法体可用，没有 Spring reprocess）。
3. **Mapper XML 刷新**：`Configuration.addMappedStatement` 被注入一行注册调用，
   agent 因此拿到运行中的 MyBatis `Configuration`（MyBatis-Plus 的
   `MybatisConfiguration` 也覆盖）。XML 变化时按 namespace 清旧条目、重新解析；
   失败回滚，不会把应用留在半坏状态。

### hotswap-agent-2.0.5.jar 的功能和逻辑

HA 不是一个额外的进程，也不是让用户再加一个 `-javaagent`。`agent/package.py` 把
`hotswap-agent-2.0.5.jar` 解包后，和 ASM、插件自己的类合并进
`agent/hotreload-agent.jar`，并替换 HA 的 MANIFEST 和默认
`hotswap-agent.properties`。

- **启动**：插件调用 `HotswapAgent.premain(args, instrumentation)`。HA 创建
  `PluginManager` / `PluginRegistry`，读取 `hotswap-agent.properties`，初始化启用的插件。
- **插件发现**：`PluginRegistry` 扫描 HA 的 `Spring`、`SpringBoot` 等插件；
  `disablePlugin` 指定的插件被跳过。本插件禁用 `MyBatis`、`MyBatisPlus`、
  `WatchResources`。
- **监听**：`autoHotswap=true` 时，`TreeWatcherNIO` 监听 class 输出目录；
  `HotswapperPlugin` 收到变化的 `.class` 后交给 `PluginManager`。
- **重定义**：`PluginManager.hotswap` 调用 `Instrumentation.redefineClasses`。
  成功打印 `RELOAD`，失败打印 JVM 异常。HA 不能突破 JVM 限制：标准 HotSpot 只允许
  方法体变化；结构变化仍需要 JBR 和 `-XX:+AllowEnhancedClassRedefinition`。
- **框架 reprocess**：HA 的 Spring / Spring Boot 插件监听类和上下文变化，在类重定义后
  reprocess bean 定义、controller 和 AOP 元数据。
- **配置参数**：`autoHotswap=true`、`disablePlugin=MyBatis`、
  `disablePlugin=MyBatisPlus`、`disablePlugin=WatchResources`、`LOGGER=info`；
  不使用 `-XX:HotswapAgent=external`。
- **许可**：HA 2.0.5 为 GPL-2.0，在合并 jar 中保持未修改；插件自身也是 GPL-2.0-only。

### MyBatis 集成

#### 为什么 HA 的 MyBatis 插件不能实现 namespace 级回滚和本插件的 MyBatis-Plus 代理兼容

HA 的 MyBatis 插件围绕 `ConfigurationProxy` / `SpringMybatisConfigurationProxy` 设计：它 patch `XMLConfigBuilder`、`XMLMapperBuilder`、`Configuration`、`MapperRegistry`、`SqlSessionFactoryBean`，刷新的是**整个 Configuration**，不是 namespace。它没有 namespace 级快照/事务：解析后如果留下 deferred statement / resultMap，也没有 API 恢复旧 namespace 和 pending parser 状态。这正是本插件需要的回滚能力。

HA 另有独立的 MyBatis-Plus 插件，但它使用 `ConfigurationPlusProxy`，并 patch `MybatisConfiguration`、`MybatisXMLMapperBuilder`、`MybatisSqlSessionFactoryBean`、`TableInfoHelper`。这会再加一层 proxy/注册包装，不是本插件要求的"不改代理链"。HA 的插件可以单独使用，但无法同时保留本插件的 registry 和原有 MyBatis-Plus / PageHelper / Flowable 代理链。

#### 本插件针对 MyBatis 的逻辑

1. **发现真实的 Configuration**：`MyBatisConfigTransformer` 用 ASM 在 `Configuration` 和 MyBatis-Plus 的 `MybatisConfiguration.addMappedStatement` 开头注入一行注册调用，把 `this` 放进 `MyBatisConfigRegistry`（弱引用）。它不碰 `MapperRegistry`、`MapperProxyFactory`、Mapper 接口和拦截器。
2. **按资源找 owner**：`MyBatisXmlReloader` 读取 namespace 后，根据每个 Configuration 的 `loadedResources` 和插件记录的资源归属，只刷新真正加载了这个文件的 Configuration；同名 namespace 的其他文件不会被误刷。
3. **按 namespace 做事务式刷新**：先备份 namespace 在 `mappedStatements`、`resultMaps`、`parameterMaps`、`keyGenerators`、`sqlFragments` 和 cache 中的条目，移除旧条目和 loaded resource，再用 `XMLMapperBuilder` 重新解析。
4. **提交前验证 deferred**：调用 MyBatis 的 pending parser，检查 namespace 对应的 `incompleteStatements` / `incompleteResultMaps` / `incompleteCacheRefs`；有未解析项就拒绝这次结果。
5. **失败回滚 / 成功提交**：失败时恢复备份的 map 和 cache，删除该 namespace 的 pending parser 状态并 unload resource，旧语句继续可用，修正文件后还能重试；成功时保留新条目并记录资源 owner。
6. **不创建代理**：插件从不创建 Mapper 代理，也不包装 `Configuration`；MyBatis-Plus、PageHelper、Flowable 原有的代理/拦截器链保持不变。

#### 同时开启会出现什么问题

- **同一批类有两个 transformer**：HA 的 Javassist transformer 给 `Configuration`、`XMLMapperBuilder`、`MapperRegistry` 等加 proxy/refresh hook，本插件的 ASM transformer 又往 `addMappedStatement` 注入注册调用，字节码修改和初始化顺序不再可控。
- **同一个 namespace 有两个 owner**：两条路径都解析同一份 mapper XML，容易报 `Mapped Statements collection already contains value for ...`，或者出现重复 `resultMap` / `sqlFragment`、namespace 只更新一半。
- **registry 指向错误对象**：HA 的 `ConfigurationProxy` 可能替换应用实际使用的 `Configuration`，而 `MyBatisConfigRegistry` 和 reloader 仍持有原对象。结果可能是日志显示刷新成功、应用查询的却是 proxy，或者反过来。
- **代理链被包两层**：HA 的 MyBatis-Plus `ConfigurationPlusProxy` / `SpringMybatisConfigurationProxy` 叠加在 MyBatis-Plus 的 `MybatisConfiguration` 和已有 Mapper 代理上，PageHelper / Flowable 的 Interceptor 可能被重复挂载、绕过或挂到错误的 Configuration 上。
- **回滚不再一致**：如果 HA 的解析在插件开始之后失败，或插件回滚而 HA 保留新状态，两条路径就会不一致，namespace 可能停留在 issue #1 描述的半坏状态。

所以 agent 启动 HA 时固定传入：

```text
disablePlugin=MyBatis
disablePlugin=MyBatisPlus
disablePlugin=WatchResources
```

HA 的类重定义和 Spring 插件仍然启用。如果去掉本插件的 XML reloader 和 registry，HA 的 MyBatis 插件可以单独使用；但那是另一套集成，不是本插件的一个配置开关。

```text
保存文件
   |
   v
OpenIDEA build.buildModule
   |
   v
target/classes 变化
   |
   v
HA TreeWatcherNIO -> HotswapperPlugin -> PluginManager
   |
   v
Instrumentation.redefineClasses
   |
   v
HA Spring 插件 reprocess bean/controller/AOP
```

wasm 组件只负责「什么时候编译」和「怎么诊断」：它不改项目的构建文件，不启动第二个
JVM，也不往项目里写文件。

## 构建

需要：Rust + `wasm32-wasip2` target、OpenIDEA 0.1.50+ 的 `openidea-plugin` CLI
（Plugin API 1.14）、JDK 9+（编译 agent）、Python 3。

```bash
./build.sh
```

构建是**可复现**的：agent jar 的条目按名称排序、时间戳固定，所以同样的源码得到同样的
字节。OpenIDEA 会在批准 `java.agent` 时记录 jar 的哈希；可复现构建意味着改插件代码后
重新构建、重新批准一次即可，日常重启 IDE 不会反复要求授权。

## 安装与使用

从 OpenIDEA 社区市场安装，或通过 `Settings › Plugins › Install Plugin from Package File…`
安装本地 `.oiplugin`。

1. `Settings › Plugins › Hot Reload` 里批准：
   - `java.agent`（高，必需，agent 会跑在你的 Java 应用里；OpenIDEA 0.1.50+ 还会为 JBR 自动带上增强重定义参数）
   - `ide.commands`（高，自动触发 IDE 构建）
   - `clipboard`（可选，复制增强 VM 参数）
   - `process:mvn`（可选，`buildBackend = maven` 时手动编译用）
2. 用 IDE 自带的 **Run / Debug** 启动 Application、Spring Boot 或 JAR Application 配置。
   插件不会新建运行配置；它只让 IDE 在原来的命令行里多一个 `-javaagent:`。
3. 改 Java 保存 → 自动 Build Module → agent 热更；改 Mapper XML 保存 → 构建把 XML
   复制到 `target/classes` → agent 刷新 namespace。

应用控制台里应看到：

```text
15:00:05.744 [hotreload] INFO  Hot Reload agent 1.3.2 (pid 65453, OpenJDK 64-Bit Server VM 17.0.14+1-b1367.22)
15:00:05.900 [hotreload] INFO  class/Spring engine: HotSwapAgent 2.0.5 (autoHotswap, Spring plugin on, MyBatis plugins off)
15:00:05.950 [hotreload] INFO  watching 1 class directories: …/target/classes
15:00:08.137 HOTSWAP AGENT: … RELOAD … Reloading classes [com.qctc.lab.service.DemoService] (autoHotswap)
15:00:08.180 [hotreload] INFO  reloaded mapper XML DemoMapper.xml -> com.qctc.lab.mapper.DemoMapper (1 statements)
```

### 命令

| 命令                                     | 快捷键              | 作用                                                                          |
| -------------------------------------- | ---------------- | --------------------------------------------------------------------------- |
| `Hot Reload: Run Current File`         | —                | 按当前文件对应的运行配置启动 executor                                                     |
| `Hot Reload: Debug Current File`       | —                | 同上，Debug 启动                                                                 |
| `Hot Reload: Run`                      | —                | 对 Services 里选中的配置启动 executor                                                     |
| `Hot Reload: Debug`                    | —                | 同上，Debug 启动                                                                 |
| `Hot Reload: Compile & Reload`         | ⌘⌥R / Ctrl+Alt+R | 立即编译当前文件所在模块；不依赖自动编译                                                        |
| `Hot Reload: Diagnose`                 | —                | 打开 Markdown 诊断页：授权、项目 JDK、输出目录、运行配置里的增强参数、agent 日志示例                        |
| `Hot Reload: Copy Enhanced VM Options` | —                | 复制 `-XX:+AllowEnhancedClassRedefinition`，用于 JBR 结构热更                        |

### Hot Reload Run / Debug

插件在 IDE 的 Run / Debug 旁边加自己的入口：

- **Hot Reload: Run Current File** / **Debug Current File**：编辑器、编辑器标签、项目树右键，按当前文件对应的运行配置启动 executor。自动识别漏掉的类要先保存配置：用 gutter 跑一次，再在运行配置选择器里 **Save '<name>' Configuration**（或在 **Edit Configurations…** 新建 Application 并选主类），之后它就在 `.openidea/run.toml` 里，这条命令能认出来；Services 那条不受影响。
- **Hot Reload: Run** / **Hot Reload: Debug**：**Services** 里运行配置的右键菜单（Spring Boot / Application / JAR Application），启动你选中的那一条

agent 绑定在 executor 上（`executor = "Hot Reload"`），所以 **IDE 自带的 Run / Debug 不带 agent，也不带插件声明的 VM option**，只有这两个入口带。插件命令传的是文本，executor 动作把它当作配置 id（或原样把 Services 参数传下去）——这个能力需要 **OpenIDEA 0.1.55**；`services.context` 本身 0.1.54 就有。

### MCP 工具

OpenIDEA 内置的 MCP 服务器还会列出本插件的两个工具，外部 agent 不用点菜单也能启动带 agent 的 JVM：

| 工具 | 参数 | 等价入口 |
| --- | --- | --- |
| `weigram_hotreload__run` | `.openidea/run.toml` 里的 `configurationId` 或 `configurationName`，或已保存配置的主类源文件 `filePath`（`line` 可选） | `Hot Reload: Run Current File` / `Hot Reload: Run` |
| `weigram_hotreload__debug` | 同上 | `Hot Reload: Debug Current File` / `Hot Reload: Debug` |

两个工具都是 `destructive`：每次调用 IDE 会请用户确认（开启 `mcpServer.runWithoutConfirmation` 时跳过），Restricted Mode 下不显示。从 MCP 工具启动需要 **OpenIDEA 0.1.63+**（包含 openidea#8549 / PR #13042）：确认后的工具调用可以运行本插件自己的 executor。更旧的 IDE 会返回 `invalid: can only ask the user from a command or event`，插件会把它换成“需要哪个版本”的提示。它们走和菜单相同的 executor，JVM 会带 agent 和 `-XX:+AllowEnhancedClassRedefinition`；返回启动的配置（`started`、`configurationId`、`configurationName`、`mainClass`、`module`）。不返回 runId——executor 动作的结果没有暴露给插件——请在 Run/Debug 工具窗口里跟进进程。程序参数、VM options 和 JDK 都取自已保存的运行配置，工具不覆盖它们。没保存过配置的主类不能用这两个工具启动，先按上面的方法在 gutter 跑一次并保存配置。

### 调试与断点

Debug 会话进行中时，agent 把**类的重定义交给 IDE 的调试器**：由 `java-debug` 自己重定义类，这样被重载类的断点仍然有效。把 **Settings › Debugger › HotSwap › Reload classes after compilation** 设成 **Always**（默认是 *Ask*），或者手动执行 **Reload Changed Classes**；触发它的是插件在保存时做的构建。Mapper XML 仍由本插件热更。

在 OpenIDEA **0.1.60+（Plugin API 1.23）** 上，新增 `@Service` 不再需要 `-Dhotreload.reloadInDebug=true`：IDE 自己重定义类之后会发出 `java-classes-redefined` 事件；插件把类名、session 和配置 id 写到 `.openidea/.hotreload-debug-reload`，agent 的轮询线程（`DebugReload`）再把最近两分钟内编译的 `.class` 交给 HotSwapAgent 的 component scanner，由它的调度线程处理。整个过程不会第二次重定义类，所以断点保持有效；即使某个新类 `java-debug` 根本没能重定义（它从未被加载），也能拿到 bean 定义。这需要可选的 `project.write` 权限；没有授权时插件只提示一次，热更行为与之前一致。因为请求是项目里的一个文件，同项目里任何调试中的 JVM 都可能响应；轮询只在“加载了 HotSwapAgent、处于调试、且没有开 `reloadInDebug`”的 JVM 里启动。

想在调试时改回由 agent 重定义类，启动加 `-Dhotreload.reloadInDebug=true`（或 `HOTRELOAD_RELOAD_IN_DEBUG=1`）：类会照常热更，但被重载类的断点需要取消再勾选一次。

`test/springboot-hotswap.sh` 实测（Run 模式）：新增 `@Service` 会出现在 bean 定义里；`Greeter` 改为 `new` 一个新类后能加载并返回新值，单进程。1.6.0 及更早的 Debug 模式下同样的改动默认不生效（`state=v1`），加 `-Dhotreload.reloadInDebug=true` 才生效（`state=extra`）；1.7.0 的上述路径目前还没有自动化 Debug 测试覆盖。

### 重新构建插件之后

agent jar 的 `Implementation-Version` 取自 `agent/VERSION`，不再跟随插件版本：只改插件时 jar 字节不变，`java.agent` 的批准继续有效；只有改 agent 代码才需要提升 `agent/VERSION`。

IDE 会把批准的 `java.agent` 绑定到 agent jar 的 SHA-256。换一个 `javac` 重新构建会改变这个哈希（实测：JBR 17 的 javac 和 JBR 25 的 javac 编同一份源码得到不同的 jar），之后 IDE 就不会再往任何启动里加 agent——包括它自带的 Run/Debug——控制台会提示 `The Java agent of plugin … was not applied`。在 **Settings › Plugins › Hot Reload** 里重新批准 `java.agent`，再重启应用即可。`build.sh` 在打包前会打印 jar 的 SHA-256，方便对比两次构建。

Compile 走状态栏点击或 `⌘⌥R`；Diagnose / Copy VM 在 Settings 的 Hot Reload 页或命令面板。
Run / Debug 不自己起 `mvn`，而是调用 IDE 的 `run.runContext` / `run.debugContext`：
上下文配置仍然是 IDE 的 Application / Spring Boot / JAR Application，所以 `javaAgents`
注入照常生效。项目树里右键文件时会先打开该文件，再执行上下文运行。

状态栏右侧的 **Hot Reload** 可点击，等同于 Compile & Reload。

> 从旧版 HotswapAgent 方案迁移时，**删掉运行配置里旧的
> `-javaagent:…/hotswap-agent-2.0.5.jar` 和 `-XX:HotswapAgent=external`**。
> 本插件的 agent 已经内置 HA 2.0.5；再挂一个外部 HA 会重复初始化/重定义。
> 不需要 `--add-opens`，agent 会在运行时打开 JDK 模块。

### 设置

Spring reprocess 会重跑 `BeanDefinitionRegistryPostProcessor`，而 mybatis-spring 的 `MapperScannerConfigurer` 不能重跑第二次。HotSwapAgent 会打一整段错误堆栈；agent 现在把它换成一行说明（“MapperScannerConfigurer 不能在重载时重跑…”）。扫描器自己的两行 `WARN`（`No MyBatis mapper was found`、`Bean already defined with the same name`）来自 webapp classloader 里独立的 logback 上下文，每次重载仍可能出现一两次，但无害。

`Hot Reload: Diagnose` 会列出最近一次重载的类：agent 把它们记录在 `.openidea/.hotreload-last-reload.json`（可以加进 .gitignore）；调试时由 java-debug 完成的重载也会记录，因为重定义都会经过 agent 的 transformer。Debug 请求文件 `.openidea/.hotreload-debug-reload` 由插件写入、agent 读取，也是运行时产物，可以一起加进 .gitignore。

| 设置          | 默认                       | 说明                                                                          |
| ----------- | ------------------------ | --------------------------------------------------------------------------- |
| 保存后自动编译     | 开                        | 关闭后仍可用命令/快捷键手动编译                                                            |
| XML 保存也触发构建 | 开                        | Mapper XML 需要先复制到 `target/classes`                                          |
| 编译方式        | `ide`                    | `ide` 调 `build.buildModule`；`maven` 只影响手动命令（自动编译始终走 IDE，避免 5 秒调用预算被 mvn 占满） |
| Maven 编译参数  | `-q -DskipTests compile` | 手动 maven 模式使用                                                               |
| 自动编译防抖（毫秒）  | 1200                     | 连续保存合并成一次构建                                                                 |
| 自动编译后回到编辑器  | 开                        | 触发 IDE 构建后把焦点从 Build 窗口还给编辑器；Build 窗口仍会打开                                   |
| 显示通知        | 开                        | 只在错误/缺授权时提示；正常热更日志在 Run 控制台                                                 |

## Capabilities and security

The marketplace lists every capability the package asks for. This plugin needs:

- **`java.agent` (high risk, required).** The agent runs arbitrary code inside the Java application JVM. It is the only way to redefine loaded classes and refresh MyBatis mapper statements without restarting. The agent is bundled from this repository, its path is validated inside the plugin package, and OpenIDEA records the jar hash when the capability is granted. On OpenIDEA 0.1.50+ the same declaration also contributes the enhanced-redefinition VM flag for JBR. Denying or revoking the grant means the application starts without the agent.
- **`ide.commands` (high risk, required).** Used to invoke `build.buildModule` after a save and, for automatic builds, `toolwindow.focusEditor`. The plugin does not build shell command strings.
- **`process:mvn` (optional).** Used only for the manual Maven fallback (`buildBackend = maven`). Automatic builds use the IDE build. The plugin does not start arbitrary programs.
- **`clipboard` (optional).** Used only by **Hot Reload: Copy Enhanced VM Options**.
- **`events` and `project.read` (low risk).** Used to observe saved files, receive `java-classes-redefined` (plugin API 1.23), and read the project's build/Java configuration.
- **`project.write` (optional, high risk).** Used only to write `.openidea/.hotreload-debug-reload`, the request the agent reads after a Debug reload. Without the grant the plugin warns once and skips the new-bean registration.

There is no network capability and no telemetry. The bundled HotSwapAgent 2.0.5 is GPL-2.0 and ASM 9.8 is BSD-3-Clause; see `agent/lib/README.md`.

## 能力边界（实测）

测试工程：`test/fixture-structure`。每个 case 启动一个**全新的 JVM**，修改后重新编译；进程 PID 始终不变。方法体 / Mapper XML 不添加 `-XX`；结构变更只在 JBR 上带 `-XX:+AllowEnhancedClassRedefinition`。以下结果来自 `test/capability.sh` 的直接测试。

### 哪些操作需要 `-XX:+AllowEnhancedClassRedefinition`

| 操作         | 是否需要该参数                             |
| ---------- | ----------------------------------- |
| 方法体        | 否                                   |
| Mapper XML | 否                                   |
| 增加/删除类注解   | 否                                   |
| 增加/删除方法/字段 | 是，仅 JBR/DCEVM                       |
| 增加接口       | 是，仅 JBR/DCEVM                       |
| 删除/替换接口    | 是，仅 JBR 21/25；JBR 11/17 和 DCEVM 仍失败 |
| 修改方法签名     | 是，仅 JBR/DCEVM                       |
| 替换父类       | 是，但仍失败，需要重启应用                       |

只有 JBR 和 DCEVM 接受该参数；标准 JDK 启动时会直接报错。方法体、Mapper XML、类注解增删不需要该参数。

### 常规 JDK（非 JBR）

| 操作         | JDK 8    | JDK 11   | JDK 17   | JDK 21   | JDK 25   |
| ---------- | -------- | -------- | -------- | -------- | -------- |
| 方法体        | ✅        | ✅        | ✅        | ✅        | ✅        |
| Mapper XML | ✅        | ✅        | ✅        | ✅        | ✅        |
| 增加方法       | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 |
| 删除方法       | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 |
| 增加字段       | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 |
| 删除字段       | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 |
| 增加类注解      | ✅        | ✅        | ✅        | ✅        | ✅        |
| 删除类注解      | ✅        | ✅        | ✅        | ✅        | ✅        |
| 增加接口       | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   |
| 删除接口       | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   |
| 替换接口       | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   | ❌ 层次变更   |
| 替换父类       | ❌ 层次变更*  | ❌ 层次变更*  | ❌ 层次变更*  | ❌ 层次变更*  | ❌ 层次变更*  |
| 修改方法签名     | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 | ❌ JVM 拒绝 |

### JBR（JetBrains Runtime）

| 操作         | JBR 11  | JBR 17  | JBR 21  | JBR 25  |
| ---------- | ------- | ------- | ------- | ------- |
| 方法体        | ✅       | ✅       | ✅       | ✅       |
| Mapper XML | ✅       | ✅       | ✅       | ✅       |
| 增加方法       | ✅       | ✅       | ✅       | ✅       |
| 删除方法       | ✅       | ✅       | ✅       | ✅       |
| 增加字段       | ✅       | ✅       | ✅       | ✅       |
| 删除字段       | ✅       | ✅       | ✅       | ✅       |
| 增加类注解      | ✅       | ✅       | ✅       | ✅       |
| 删除类注解      | ✅       | ✅       | ✅       | ✅       |
| 增加接口       | ✅       | ✅       | ✅       | ✅       |
| 删除接口       | ❌ 层次变更  | ❌ 层次变更  | ✅       | ✅       |
| 替换接口       | ❌ 层次变更  | ❌ 层次变更  | ✅       | ✅       |
| 替换父类       | ❌ 层次变更* | ❌ 层次变更* | ❌ 层次变更* | ❌ 层次变更* |
| 修改方法签名     | ✅       | ✅       | ✅       | ✅       |

JBR 11 使用的是 `JBR-11.0.15.10-2043.56-dcevm`（DCEVM 构建），行为与 JBR 17 一致；删除/替换接口在 11 和 17 上失败，JBR 21/25 支持。

### DCEVM

| 操作         | DCEVM 8u282 | DCEVM 11.0.15+1 |
| ---------- | ----------- | --------------- |
| 方法体        | ✅           | ✅               |
| Mapper XML | ✅           | ✅               |
| 增加方法       | ✅           | ✅               |
| 删除方法       | ✅           | ✅               |
| 增加字段       | ✅           | ✅               |
| 删除字段       | ✅           | ✅               |
| 增加类注解      | ✅           | ✅               |
| 删除类注解      | ✅           | ✅               |
| 增加接口       | ✅           | ✅               |
| 删除接口       | ❌ 层次变更      | ❌ 层次变更          |
| 替换接口       | ❌ 层次变更      | ❌ 层次变更          |
| 替换父类       | ❌ 层次变更*     | ❌ 层次变更*         |
| 修改方法签名     | ✅           | ✅               |

DCEVM 8u282 / 11.0.15+1 均为 macOS x86_64 构建，本机是 Apple Silicon，通过 Rosetta 运行。两者的结构能力与 JBR 17 一致：增删方法/字段、类注解、增加接口、修改方法签名可用；删除/替换接口和替换父类仍失败。

\* 替换父类属于类层次变更。标准 JDK、JBR、DCEVM 热更都不支持，JRebel 也不会重载，只能重启应用。

结论：

- **方法体在 JDK 8–25 上开箱可用**，不需要 `-XX`；Mapper XML 由自研 reloader 处理，也不需要 `-XX`。
- **类注解的增删在标准 JDK 上也可用**（实测 JDK 8 / 11 / 17 / 21 / 25 都通过）；JBR 上同样可用。
- **增删方法/字段、修改方法签名**在标准 JDK 上失败；JBR 11 / 17 / 21 / 25 都通过。方法签名改变后旧方法被替换，调用方需要按新签名重新编译。
- **增加接口**在 JBR 11 / 17 / 21 / 25 都可用；**删除/替换接口**在 JBR 11 / 17 上仍失败，在 JBR 21 / 25 上通过。
- **替换父类**在三个 JBR 版本上都失败，需要重启；这是 JVM 的结构限制。
- **DCEVM 8u282 / 11.0.15+1** 的结构能力与 JBR 17 一致：增删方法/字段、类注解、增加接口、修改方法签名可用；删除/替换接口、替换父类失败。两者是 x86_64 构建，在 Apple Silicon 上通过 Rosetta 运行。
- Mapper XML 解析失败时，agent 会恢复旧 statement 并打印错误，应用继续可用。
- **Spring bean / controller / AOP** 由 HA 2.0.5 的 Spring 插件 reprocess；实测新增 `@GetMapping` 后直接返回 200，不需要重启。
- **Spring XML 配置（`applicationContext.xml`）不热更**：为了保证 mapper XML 不被 HA 当成 Spring bean 定义解析，agent 关闭了 HA 的 `registerResourceListeners`。Java Config / Spring Boot 项目不受影响。
- **MyBatis / MyBatis-Plus 的 HA 插件关闭**：mapper XML 由自研 reloader 处理；mapper 接口本身的增删方法走 HA 类重定义，但 MyBatis 的 mapper 注册是否刷新未单独回归。
- **`@Value` 字段**：`application.properties` 变化后，agent 直接用改后的文件重新解析 `${…}` 并写回运行中的单例（实测立即生效，不需要重启；yml 暂不支持，走 HA 的原有路径）；`@ConfigurationProperties` 由 HA 的 Spring 插件重绑定，在部分 JVM 上不生效（夹具标 `INFO`）。
- IDE 的 `javaAgents` 不覆盖 Maven/Gradle goal、JUnit、Tomcat、远程 JVM；这些启动方式如果确实需要，得自己加 `-javaagent`。

### 运行这些能力测试

```bash
# 常规 JDK 或 JBR 都直接传入
JAVA=/path/to/jdk/bin/java ./test/capability.sh
```

每个 case 单独启动 JVM，失败的结构变更不会污染下一个 case。

### Build 窗口报 `cannot start mvn`？

自动编译调用 IDE 的 `build.buildModule`，最终由 OpenIDEA 的 Maven 集成执行。如果 PATH 里没有
`mvn`，Build 窗口会报 `cannot start mvn: No such file or directory`。两种修法：

- 在 `Settings › Build, Execution, Deployment › Maven` 把 **Maven home path** 指到本机 Maven；
- 或把 Maven 的 `bin` 加进 PATH（本次验证机器上放的是 `/opt/homebrew/bin/mvn` 包装脚本）。

插件不会自己下载或安装 Maven。

### 没有输出目录？

agent 启动时会打印 `watching N class directories`。如果没有这一行或 `N = 0`：

- 用 **IDE 的 Application / Spring Boot / JAR Application 配置**，不要用 Maven goal；
- 不要用 `spring-boot:repackage` 后的 fat jar（类在 `BOOT-INF/classes`，不是 exploded）；
- `mvn spring-boot:run` 是 exploded classpath，可以使用；
- 多模块工程从根目录启动也可以：`java.class.path` 会包含各模块的 `target/classes`。

## 测试

仓库自带七个不依赖 IDE 的测试/矩阵脚本：

### 测试用例

| 脚本 | 覆盖内容 | 运行要求 |
| --- | --- | --- |
| `test/e2e.sh` | 普通 MyBatis 的 Mapper XML 刷新 + 方法体重定义 | JDK 8+ |
| `test/multimodule.sh` | A→B Maven 多模块：两个输出目录都被监听；只重编译 B 时 A 看到 B 的新方法体；随后 A 自身也能重定义；进程不重启 | JDK 8+、Maven |
| `test/mybatis-plus-xml.sh` | MyBatis-Plus 注入的 `selectList` 在 resultMap-only XML 刷新后仍存在；XML 语句随后从 `XML1` 刷到 `XML2` | JDK 8+、Maven |
| `test/springboot-hotswap.sh` | 同一个 Spring Boot + MyBatis-Plus 应用：注入的 `selectList`、mapper XML `XML1`→`XML2`、`@Value` 字段重载、`@ConfigurationProperties` 重绑定、新增 `@Service`、已有类 `new` 新类、旧栈帧提示；单进程（`jdk-matrix.sh` 在 JDK 17+ 自动运行）。`@Value` 由 agent 写回，`@ConfigurationProperties` 和 new-bean 扫描走 HotSwapAgent，在不适用的 JVM 上输出 `INFO` 而不算失败。 | JDK 17+、Maven |
| `test/structure.sh` | 结构变更矩阵，每个 case 独立 JVM | JBR；脚本自动加 `-XX:+AllowEnhancedClassRedefinition` |
| `test/reloader-regression.sh` | Mapper XML 延迟解析错误回滚、按 `Configuration` 定向刷新、保留注入的 BaseMapper 语句 | JDK 8+ |
| `test/capability.sh` | 按操作类型逐个探测，每个 case 新 JVM | JDK、JBR 或 DCEVM |
| `test/jdk-matrix.sh` | 对每个已安装 JDK 运行 e2e、多模块、MyBatis-Plus 和结构测试 | 已发现的 JDK |

```bash
# 方法体 + Mapper XML；JDK 8 / 11 / 17 / 21 / 25 都可跑
./test/e2e.sh

# A 依赖 B：只重新编译 B，A 的下一次调用要看到 B 的新方法体
./test/multimodule.sh

# MyBatis-Plus：XML 刷新不能删掉注入的 BaseMapper 语句
./test/mybatis-plus-xml.sh

# 结构变更矩阵；必须用 JBR，并自动带 -XX:+AllowEnhancedClassRedefinition
JAVA=/path/to/jbr/bin/java ./test/structure.sh

# 延迟解析错误回滚 + 按 Configuration 定向刷新（issue #1 回归）
./test/reloader-regression.sh

# 按操作类型逐个测试；常规 JDK、JBR 或 DCEVM 都可用
JAVA=/path/to/jdk/bin/java ./test/capability.sh
JAVA=/path/to/dcevm/bin/java ./test/capability.sh

# 对每个已安装 JDK 分别跑 e2e/multimodule/MyBatis-Plus/structure
./test/jdk-matrix.sh
```

所有脚本都不依赖 IDE；`jdk-matrix.sh` 会对每个已发现的 JDK 运行表格中的 e2e、多模块、MyBatis-Plus 和结构测试。

`test/jdk-matrix.sh` 默认用 `/usr/libexec/java_home -V` 发现的 JDK；也可以指定：

```bash
# 也可以把下载的 JBR 目录交给脚本
JBR_MATRIX_DIR=/path/to/jbr ./test/jdk-matrix.sh

# 或显式指定所有 JDK
JDK_MATRIX_HOMES="$JAVA8:$JAVA11:$JBR17:$JBR21:$JBR25:$JAVA21:$JAVA25" \
  ./test/jdk-matrix.sh
```

按操作类型的真实能力以上面的“能力边界”三张表为准；`test/jdk-matrix.sh` 只负责按 JDK 运行 e2e/MyBatis-Plus/structure，不再改写 README。

JDK 8 使用 fixture 的 `jdk8` Maven profile，自动切到 H2 1.4.200；其他 JDK 使用 H2 2.3。

### 直接操作 OpenIDEA 的实测

在 OpenIDEA 0.1.48 里打开 `test/fixture-structure`，使用 linked plugin
`weigram.hotreload`，运行配置：

```text
JBR 17
-XX:+AllowEnhancedClassRedefinition
demo.App
```

Run 控制台中的实际命令行包含：

```text
-javaagent:/.../agent/hotreload-agent.jar
```

说明 `javaAgents` 注入生效。然后在 IDE 打开项目、修改 `Target.java` 并保存：

- 方法体：状态文件从 `value=A` 变为 `value=V2`，通过；
- 增加方法/字段/类注解：`extra=YES field=YES deprecated=true`，通过；
- 增加接口：`marker=YES`，通过；
- 删除/替换接口、替换父类：控制台报
  `attempted to change superclass or interfaces`；替换失败后继续改其他结构不会恢复，
  需要重启应用。

IDE 测试使用 `test/fixture-structure/.openidea/run.toml` 本地运行配置；该文件不提交。

## 待办 / 已知缺陷

按“谁能推动”分组；修好一项就从这里删掉。

### 需要上游（已提 issue）

- [x] **Debug 会话里的框架刷新**：Plugin API 1.23 / OpenIDEA 0.1.60 增加了 `java-classes-redefined` 事件；插件订阅后，1.7.0 由 agent 把刚编译的 Spring 类补注册进 bean 定义，不再重定义类，断点保持有效。见 [#9193](https://github.com/l0ng-ai/openidea/issues/9193)
- [ ] **IDE 忽略 `notLoaded`**：`java-debug` 仍会返回没能重定义的新类，而 `src/features/debugger/hotswap.ts` 在 v0.1.62 里仍只读 `changedClasses`；全新类里的断点要等类被加载才会校验。插件的 `java-classes-redefined` 处理函数也只能拿到 `classes`，拿不到 `notLoaded`，目前靠扫描 class 文件绕过。同一个 issue。
- [ ] **Services 菜单重复**：IDE 自己生成的 `Run '…' with Hot Reload` 和本插件的 `Hot Reload: Run/Debug` 会同时出现，没有 API 能隐藏其中一套。
- [ ] **Maven/Gradle goal、JUnit、Tomcat、远程/容器运行目标没有 agent**：`[[contributes.javaAgents]]` 只覆盖本机的 Application / Spring Boot / JAR Application。
- [x] **MCP 工具不能启动插件的 executor**：openidea#8549 / PR #13042 之后（0.1.63 起），用户确认过的 `destructive` 工具可以运行本插件自己的 `pluginExecutor.<id>.run|.debug`，所以重新声明了 `weigram_hotreload__run` / `__debug`（1.11.0）。仍未解决：工具结果不是 run id；确认框只显示工具描述、看不到参数；启动前的任务计入工具 5 秒预算；IDE 拒绝启动时工具仍返回成功。

### JVM 限制（插件改不了）

- [ ] **替换父类**：所有 JVM 都拒绝，只能重启。
- [ ] **删除 / 替换接口**：只有 JBR 21/25 支持，JBR 11/17 和 DCEVM 会因层次变更失败。
- [ ] **旧栈帧**：已经在栈上的方法继续跑旧字节码，一个长请求看不到改动；agent 现在会提示，但只有重启能清掉。
- [ ] **静态初始化块不会重跑**。

### 插件侧待办

- [ ] **gutter 临时配置**：`.run/*.run.xml`、`.idea/runConfigurations` 会被 IDE 导入并保存，编辑器入口对它们有效；只跑一次的 gutter 临时配置不会写进 run.toml，也没有插件能用的 id。需要 IDE 提供“运行当前临时配置”的 API。
- [ ] **重载时的 Mapper 扫描告警**：`ClassPathMapperScanner` 的两行 WARN 仍会出现（webapp classloader 有独立的 logback 上下文，agent 改级别到不了那里）。错误堆栈已经过滤。
- [ ] **`application.yml` 里的 `@Value`**：目前只重新读取 `.properties` 并写回字段；yml 变化仍依赖 HA 的属性重载，在部分 JVM 上不会重新绑定。
- [ ] **Spring XML（`applicationContext.xml`）** 故意不热更（关闭 HA 资源监听，避免 mapper XML 被当 bean 定义解析），保持“只能重启”的说明。

### 需要跟进的依赖

- [ ] **HotSwapAgent 更新**：内嵌的 `agent/lib/hotswap-agent-2.0.5.jar` 已是最新发布版（2026-11-10）。2.0.6 发布后升级 jar，重跑 `test/jdk-matrix.sh` 和 `test/springboot-hotswap.sh`，并核对上游届时已发布的：静态字段/静态初始化重新初始化（`Report and reinitialize changed static fields of a redefined class`、`Remember digests of the static initializers of classes`）、bean 定义扫描器接收新类（`Offer a new class to every scanner of its base package`）、MyBatis mapper XML 重载。前两项能直接消掉上面“静态初始化”和部分“新 bean”待办。当前 2.0.5 自带的新 bean 扫描和属性重绑定依赖 JVM（Spring Boot 夹具在 JDK 21/25、JBR 25 上对这两项输出 `INFO`）；1.7.0 的 Debug 路径绕开了这个差异，直接向 `ClassPathBeanRefreshCommand` 提交任务。

### 待补测试

- [ ] 端到端调试测试：断点 + 热更，断言断点仍能命中（需要驱动 IDE，不只是 agent）。

## 开发

```bash
cargo test                       # wasm 逻辑（纯函数 + mock host）
./build.sh                       # agent + wasm + check

# 端到端：plain MyBatis + XML 刷新 + 类重定义，断言进程只启动一次
MVN=/path/to/mvn ./test/e2e.sh
```

`test/e2e.sh` 默认用 `java`/`javac`/`mvn`；JDK 不是 11+ 时会跳过（fixture 的 H2 需要
Java 11，JDK 8 的类重定义已单独验证）。

agent 源码在 `agent/src/com/hotreload/agent/`：

| 文件                         | 作用                                                                                 |
| -------------------------- | ---------------------------------------------------------------------------------- |
| `HotReloadPremain`         | `premain` / `agentmain` 入口                                                         |
| `Agent`                    | 打开 JDK 模块、启动 HA 2.0.5、注册 transformer、启动 XML watcher                                |
| `JdkModuleOpens`           | `Instrumentation.redefineModule` 打开 `java.lang` / `java.beans` 等包，替代 `--add-opens` |
| `HotswapSpringPatch`       | 关掉 HA 的 Spring XML 资源监听，避免 mapper XML 被当成 Spring bean 定义                           |
| `Watcher`                  | 轮询输出目录；HA 模式下只处理 XML，回退模式处理 class + XML                                            |
| `ClassRedefiner`           | HA 不可用时的回退 `redefineClasses`，结构变更失败时给出 JBR 修复步骤                                    |
| `MyBatisConfigTransformer` | 给 `addMappedStatement` 注入注册调用（ASM）                                                 |
| `MyBatisConfigRegistry`    | 活着的 `Configuration` 弱引用列表                                                          |
| `MyBatisXmlReloader`       | 按 namespace 清旧条目、`XMLMapperBuilder` 重解析、失败回滚                                       |

## 许可

插件与 agent：GPL-2.0-only（见 `LICENSE`）。
内置 ASM 9.8：BSD-3-Clause（见 `agent/lib/README.md`）。
内置 HotSwapAgent 2.0.5：GPL-2.0（见 `agent/lib/README.md`）。
Wasm 使用 Apache-2.0 的 OpenIDEA 插件 SDK 构建（见 `NOTICE`）。
