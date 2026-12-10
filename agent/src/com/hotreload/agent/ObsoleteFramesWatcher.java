package com.hotreload.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Says when a reload only affects later calls.
 *
 * <p>A method already on a thread's stack keeps running the old bytecode until
 * it returns: the JVM cannot replace a frame in the middle of a call. When a
 * class is redefined (by this agent, HotSwapAgent or the IDE's java-debug), the
 * classes are remembered and, a moment later, every thread's stack is checked;
 * a redefined class still on a stack gets one warning.</p>
 */
final class ObsoleteFramesWatcher {

    private static final Map<String, Long> PENDING = new ConcurrentHashMap<String, Long>();
    private static final long SETTLE_MS = 400L;
    private static volatile boolean started;

    private ObsoleteFramesWatcher() {
    }

    static void install(Instrumentation instrumentation) {
        try {
            instrumentation.addTransformer(new ClassFileTransformer() {
                @Override
                public byte[] transform(ClassLoader loader, String className,
                                        Class<?> classBeingRedefined,
                                        ProtectionDomain protectionDomain, byte[] bytes) {
                    if (classBeingRedefined != null && className != null) {
                        String name = className.replace('/', '.');
                        if (!name.startsWith("com.hotreload.") && !name.startsWith("org.hotswap.")) {
                            PENDING.put(name, System.currentTimeMillis());
                            ReloadJournal.record(name);
                        }
                    }
                    return null;
                }
            }, false);
            ensureWatcher();
            Log.debug("obsolete-frame watcher installed");
        } catch (Throwable unavailable) {
            Log.debug("obsolete-frame watcher unavailable: " + unavailable);
        }
    }

    private static synchronized void ensureWatcher() {
        if (started) {
            return;
        }
        started = true;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        Thread.sleep(200L);
                        long now = System.currentTimeMillis();
                        for (Map.Entry<String, Long> entry : PENDING.entrySet()) {
                            if (now - entry.getValue().longValue() < SETTLE_MS) {
                                continue;
                            }
                            String name = entry.getKey();
                            if (PENDING.remove(name) != null && onStack(name)) {
                                Log.warn("重载的 " + name + " 仍在栈上执行：当前这次调用还是旧代码，"
                                        + "新请求会使用新代码（重启可强制清除）");
                            }
                        }
                    } catch (InterruptedException stopped) {
                        return;
                    } catch (Throwable ignored) {
                        // keep the watcher alive
                    }
                }
            }
        }, "hotreload-obsolete-frames");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private static boolean onStack(String className) {
        try {
            for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                for (StackTraceElement frame : entry.getValue()) {
                    if (className.equals(frame.getClassName())) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
            // a thread dump failure means "unknown": do not warn
        }
        return false;
    }
}
