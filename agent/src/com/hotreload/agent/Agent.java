package com.hotreload.agent;

import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Agent bootstrap.
 *
 * <p>Two engines share one jar:</p>
 *
 * <ul>
 *   <li><b>HotSwapAgent 2.0.5</b> reloads changed classes and lets its Spring
 *       plugin reprocess beans, controllers and AOP metadata. It is started by
 *       calling {@code HotswapAgent.premain} directly, so no
 *       {@code -XX:HotswapAgent=external} is needed (that option is what broke
 *       JDK 21 in the old plugin).</li>
 *   <li><b>This agent's XML reloader</b> owns MyBatis mapper XML. HA's MyBatis
 *       and MyBatis-Plus plugins are disabled so the same file is not parsed
 *       twice and MyBatis-Plus / Flowable proxies are left alone.</li>
 * </ul>
 *
 * <p>If HotSwapAgent cannot be started, the fallback is this agent's own
 * {@link ClassRedefiner}, which covers method bodies and JBR-enhanced schema
 * changes but has no Spring plugin.</p>
 */
final class Agent {

    private static final AtomicBoolean STARTED = new AtomicBoolean();

    /**
     * HA premain arguments. One {@code disablePlugin} per plugin: HA splits on
     * commas, so a single argument with a comma-separated value would only
     * disable the first name.
     */
    private static final String HOTSWAP_AGENT_ARGS =
            "autoHotswap=true"
            + ",disablePlugin=MyBatis"
            + ",disablePlugin=MyBatisPlus"
            + ",disablePlugin=WatchResources"
            + ",LOGGER=warning";

    private Agent() {
    }

    static void start(String argument, Instrumentation instrumentation) {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }

        AgentArgs args = AgentArgs.parse(argument);
        Log.setVerbose(args.verbose);

        String vm = System.getProperty("java.vm.name", "JVM") + " "
                + System.getProperty("java.vm.version", "");
        Log.info("Hot Reload agent " + version() + " (pid " + pid() + ", " + vm.trim() + ")");
        if (isJetBrainsRuntime()) {
            Log.info("JetBrains Runtime 检测到：方法体热更开箱可用；结构热更需要 "
                    + "-XX:+AllowEnhancedClassRedefinition。OpenIDEA 0.1.50+ 的 IDE 运行配置会自动加；"
                    + "其他启动方式请在 VM options 里手动加。");
        }

        // HotSwapAgent reflects into java.base; open the packages at runtime so
        // the IDE's -javaagent injection (plus API 1.14 vmOptions) is enough.
        List<Path> classDirs = ClassDirs.discover(args);
        ReloadJournal.start(classDirs);
        ObsoleteFramesWatcher.install(instrumentation);
        boolean modulesOpen = JdkModuleOpens.open(instrumentation);

        // Register our transformer before HA starts, so MyBatis Configuration
        // classes (loaded later by the application) are seen by it.
        try {
            instrumentation.addTransformer(new MyBatisConfigTransformer(), false);
            // Stop HA's Spring plugin from parsing MyBatis mapper XML as a
            // Spring bean-definition file; our XML reloader handles it.
            instrumentation.addTransformer(new HotswapSpringPatch(), false);
            instrumentation.addTransformer(new SpringContextPatch(), false);
        } catch (Throwable failure) {
            Log.error("cannot register the agent transformers", failure);
        }

        boolean hotswapAgent = modulesOpen && startHotswapAgent(instrumentation);
        if (hotswapAgent) {
            // HA owns class reloading (and therefore Spring plugin events);
            // this watcher now only refreshes mapper XML.
            args.classes = false;
            Log.info("class/Spring engine: HotSwapAgent 2.0.5 (autoHotswap, Spring plugin on, MyBatis plugins off)");
        } else {
            args.classes = true;
            Log.warn("HotSwapAgent 未加载：退回自研类重定义，方法体和 XML 可用，但没有 Spring bean/controller reprocess");
        }
        Log.info("Mapper XML reload: " + (args.xml ? "on (custom namespace reloader)" : "off"));

        // Debug default: java-debug redefines the classes and keeps the
        // breakpoints. Spring still has to learn about classes that were
        // compiled for the first time; the plugin's `java-classes-redefined`
        // handler writes the request this poller reads.
        if (hotswapAgent && isDebugging() && !reloadInDebug()) {
            DebugReload.start(instrumentation, classDirs);
        }

        if (args.classes || args.xml) {
            Thread watcher = new Thread(new Watcher(instrumentation, args), "hotreload-watcher");
            watcher.setDaemon(true);
            watcher.setPriority(Thread.MIN_PRIORITY);
            watcher.start();
        }
    }

    private static boolean startHotswapAgent(Instrumentation instrumentation) {
        try {
            ClassLoader loader = Agent.class.getClassLoader();
            Class<?> agent = Class.forName("org.hotswap.agent.HotswapAgent", true, loader);
            Method premain = agent.getMethod("premain", String.class, Instrumentation.class);
            installHotswapLogger();
            premain.invoke(null, hotswapAgentArgs(), instrumentation);
            installHotswapLogger();
            quietHotswapInfo();
            return true;
        } catch (InvocationTargetException failure) {
            Log.warn("HotSwapAgent premain failed: " + failure.getCause());
            return false;
        } catch (Throwable failure) {
            Log.warn("HotSwapAgent is not available: " + failure);
            return false;
        }
    }

    /**
     * Debugging: the JVM drops the JDI breakpoints of a class when it is
     * redefined, and an outside agent cannot re-install them. So while a JDWP
     * agent is attached the class reloading is left to the IDE's own debugger
     * (java-debug: "Reload classes after compilation" or "Reload Changed
     * Classes"), which keeps the breakpoints, and only Mapper XML reloads here.
     * `-Dhotreload.reloadInDebug=true` hands class reloading back to this agent.
     */
    private static String hotswapAgentArgs() {
        if (!isDebugging()) {
            return HOTSWAP_AGENT_ARGS;
        }
        if (reloadInDebug()) {
            Log.info("调试中且 hotreload.reloadInDebug=true：由 agent 重定义类；"
                    + "该类的断点会失效，需要在 IDE 里取消再勾选一次断点");
            return HOTSWAP_AGENT_ARGS;
        }
        Log.info("调试中：类重定义交给 IDE 的 Java 调试器（Settings › Debugger › HotSwap › "
                + "Reload classes after compilation = Always，或手动 Reload Changed Classes），断点保持有效；"
                + "Mapper XML 仍由本插件热更。要改回 agent 重定义，加 -Dhotreload.reloadInDebug=true");
        // The packaged hotswap-agent.properties also sets autoHotswap=true, so
        // disabling the Hotswapper plugin is what actually stops HA from
        // redefining classes on a file change.
        return HOTSWAP_AGENT_ARGS.replace("autoHotswap=true", "autoHotswap=false")
                + ",disablePlugin=Hotswapper";
    }

    private static boolean reloadInDebug() {
        return Boolean.parseBoolean(System.getProperty("hotreload.reloadInDebug", "false"))
                || Boolean.parseBoolean(System.getenv("HOTRELOAD_RELOAD_IN_DEBUG"));
    }

    private static boolean isDebugging() {
        try {
            for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                String lower = argument.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith("-agentlib:jdwp") || lower.startsWith("-xrunjdwp")
                        || lower.contains("jdwp=")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // no runtime bean: assume not debugging
        }
        return false;
    }

    /** HA keeps INFO for its own chatter; the IDE console only needs warnings and reloads. */
    private static void quietHotswapInfo() {
        try {
            ClassLoader loader = Agent.class.getClassLoader();
            Class<?> logger = Class.forName("org.hotswap.agent.logging.AgentLogger", true, loader);
            Class<?> levelType = Class.forName("org.hotswap.agent.logging.AgentLogger$Level", true, loader);
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object warning = Enum.valueOf((Class) levelType, "WARNING");
            logger.getMethod("setLevel", levelType).invoke(null, warning);
            Log.debug("HotSwapAgent root log level set to WARNING");
        } catch (Throwable unavailable) {
            Log.debug("cannot set the HotSwapAgent log level: " + unavailable);
        }
    }

    private static void installHotswapLogger() {
        try {
            ClassLoader loader = Agent.class.getClassLoader();
            Class<?> logger = Class.forName("org.hotswap.agent.logging.AgentLogger", true, loader);
            Class<?> handler = Class.forName("org.hotswap.agent.logging.AgentLoggerHandler", true, loader);
            Object custom = Class.forName("com.hotreload.agent.HotswapLogHandler", true, loader)
                    .getDeclaredConstructor().newInstance();
            logger.getMethod("setHandler", handler).invoke(null, custom);
            Log.debug("HotSwapAgent log handler installed: " + custom.getClass().getName());
        } catch (Throwable unavailable) {
            Log.warn("HotSwapAgent logger handler is unavailable: " + unavailable);
        }
    }

    private static String version() {
        try {
            Package info = Agent.class.getPackage();
            if (info != null && info.getImplementationVersion() != null) {
                return info.getImplementationVersion();
            }
        } catch (Throwable ignored) {
            // fall through
        }
        return "1.8.0";
    }

    private static boolean isJetBrainsRuntime() {
        String vendor = System.getProperty("java.vm.vendor", "") + " "
                + System.getProperty("java.vm.name", "");
        return vendor.toLowerCase().contains("jetbrains");
    }

    private static String pid() {
        try {
            String name = ManagementFactory.getRuntimeMXBean().getName();
            int at = name.indexOf('@');
            return at > 0 ? name.substring(0, at) : name;
        } catch (Throwable unavailable) {
            return "unknown";
        }
    }
}
