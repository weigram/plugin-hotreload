package com.hotreload.agent;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Refreshes Spring after a Debug session's own HotSwap reload.
 *
 * <p>In Debug the class redefinition is left to the IDE's java-debug so JDI
 * breakpoints keep working, but java-debug only redefines classes that are
 * already loaded. A class compiled for the first time is never loaded, so its
 * {@code @Service} / {@code @Component} never gets a bean definition. The
 * plugin hears the host's API 1.23 {@code java-classes-redefined} event and
 * writes the request file; this poller reads it and hands the class files that
 * were compiled just before the reload to HotSwapAgent's component scanner,
 * without redefining anything.</p>
 */
final class DebugReload {

    private static final long POLL_MS = 800L;
    /** Class files written this long before the reload are the ones it compiled. */
    private static final long COMPILE_WINDOW_MS = 120_000L;

    private static volatile boolean started;

    private DebugReload() {
    }

    static void start(final Instrumentation instrumentation, final List<Path> dirs) {
        final Path request = ReloadJournal.debugRequestFile();
        if (request == null) {
            return;
        }
        synchronized (DebugReload.class) {
            if (started) {
                return;
            }
            started = true;
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                poll(instrumentation, dirs, request);
            }
        }, "hotreload-debug-reload");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
        Log.debug("debug reload requests: " + request);
    }

    private static void poll(Instrumentation instrumentation, List<Path> dirs, Path request) {
        // A request left over from a previous Debug session is history, not a
        // reload: only a write after this JVM started matters.
        long seen = lastModified(request);
        while (true) {
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException stopped) {
                return;
            }
            try {
                if (!Files.isRegularFile(request)) {
                    continue;
                }
                long modified = Files.getLastModifiedTime(request).toMillis();
                if (modified == seen) {
                    continue;
                }
                seen = modified;
                Request parsed = Request.read(request);
                if (parsed == null) {
                    continue;
                }
                apply(instrumentation, dirs, parsed);
            } catch (Throwable failure) {
                Log.debug("debug reload request failed: " + failure);
            }
        }
    }

    private static long lastModified(Path file) {
        try {
            return Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : -1L;
        } catch (IOException missing) {
            return -1L;
        }
    }

    private static void apply(Instrumentation instrumentation, List<Path> dirs, Request request) {
        ClassLoader appLoader = null;
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (appLoader == null && isSpringType(type.getName())) {
                appLoader = type.getClassLoader();
            }
        }
        if (appLoader == null) {
            Log.debug("no Spring classes loaded; nothing to refresh");
            return;
        }
        Set<String> basePackages = basePackages(appLoader);
        if (basePackages.isEmpty()) {
            Log.debug("no Spring component scan registered; nothing to refresh");
            return;
        }
        long since = request.at - COMPILE_WINDOW_MS;
        Set<String> scheduled = new LinkedHashSet<String>();
        for (Path root : dirs) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            scan(root, since, basePackages, scheduled, appLoader);
        }
        if (!scheduled.isEmpty()) {
            Log.info("Debug 热更：为 " + scheduled.size()
                    + " 个新编译的 Spring 类安排 bean 注册（断点保持不变）");
        }
    }

    private static void scan(final Path root, final long since,
                             final Set<String> basePackages, final Set<String> scheduled,
                             final ClassLoader appLoader) {
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    if (!name.endsWith(".class")) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (attrs.lastModifiedTime().toMillis() < since) {
                        return FileVisitResult.CONTINUE;
                    }
                    String className = Watcher.className(root, file);
                    if (className == null || scheduled.contains(className)) {
                        return FileVisitResult.CONTINUE;
                    }
                    try {
                        byte[] bytes = Files.readAllBytes(file);
                        for (String basePackage : basePackages) {
                            if (under(className, basePackage)
                                    && schedule(appLoader, basePackage, className, bytes)) {
                                scheduled.add(className);
                                break;
                            }
                        }
                    } catch (Throwable failure) {
                        Log.debug("cannot refresh " + className + ": " + failure);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException failure) {
            Log.debug("cannot scan " + root + ": " + failure);
        }
    }

    /**
     * Hands one class file to HotSwapAgent's own refresh command, so the
     * scanner runs on its scheduler thread instead of this one.
     */
    private static boolean schedule(ClassLoader appLoader, String basePackage, String className, byte[] bytes) {
        try {
            Class<?> managerClass = Class.forName("org.hotswap.agent.config.PluginManager", true, appLoader);
            Object manager = managerClass.getMethod("getInstance").invoke(null);
            Class<?> schedulerClass = Class.forName("org.hotswap.agent.command.Scheduler", true, appLoader);
            Object scheduler = managerClass.getMethod("getScheduler").invoke(manager);
            Class<?> commandClass = Class.forName("org.hotswap.agent.command.Command", true, appLoader);
            Class<?> refreshClass = Class.forName(
                    "org.hotswap.agent.plugin.spring.scanner.ClassPathBeanRefreshCommand", true, appLoader);
            Constructor<?> constructor = refreshClass.getConstructor(
                    ClassLoader.class, String.class, String.class, byte[].class, schedulerClass);
            Object command = constructor.newInstance(appLoader, basePackage, className, bytes, scheduler);
            schedulerClass.getMethod("scheduleCommand", commandClass).invoke(scheduler, command);
            return true;
        } catch (Throwable failure) {
            Log.debug("cannot schedule a bean refresh for " + className + ": " + failure);
            return false;
        }
    }

    /** The base packages of the component scans the application registered. */
    private static Set<String> basePackages(ClassLoader appLoader) {
        Set<String> packages = new LinkedHashSet<String>();
        try {
            Class<?> agentClass = Class.forName(
                    "org.hotswap.agent.plugin.spring.scanner.ClassPathBeanDefinitionScannerAgent",
                    true, appLoader);
            Field instancesField = agentClass.getDeclaredField("instances");
            instancesField.setAccessible(true);
            Object instances = instancesField.get(null);
            if (!(instances instanceof Map)) {
                return packages;
            }
            Field basePackagesField = agentClass.getDeclaredField("basePackages");
            basePackagesField.setAccessible(true);
            for (Object scannerAgent : ((Map<?, ?>) instances).values()) {
                Object names = basePackagesField.get(scannerAgent);
                if (names instanceof Iterable) {
                    for (Object name : (Iterable<?>) names) {
                        if (name instanceof String && !((String) name).isEmpty()) {
                            packages.add((String) name);
                        }
                    }
                }
            }
        } catch (Throwable failure) {
            Log.debug("cannot read the Spring base packages: " + failure);
        }
        return packages;
    }

    private static boolean under(String className, String basePackage) {
        return className.equals(basePackage) || className.startsWith(basePackage + ".");
    }

    private static boolean isSpringType(String name) {
        return name.startsWith("org.springframework.");
    }

    /** The request file the plugin writes: `at=<millis>` and one `class=` line per redefinition. */
    private static final class Request {
        final long at;

        private Request(long at) {
            this.at = at;
        }

        static Request read(Path file) {
            try {
                long at = 0L;
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (line.startsWith("at=")) {
                        try {
                            at = Long.parseLong(line.substring(3).trim());
                        } catch (NumberFormatException ignored) {
                            // keep the fallback
                        }
                    }
                }
                if (at <= 0L) {
                    at = System.currentTimeMillis();
                }
                return new Request(at);
            } catch (IOException failure) {
                return null;
            }
        }
    }
}
