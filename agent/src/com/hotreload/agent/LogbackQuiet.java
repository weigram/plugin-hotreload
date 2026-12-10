package com.hotreload.agent;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A Spring reprocess makes mybatis-spring scan its mappers again, which logs
 * "No MyBatis mapper was found" and "Bean already defined with the same name".
 * Those happen only around a reload, so the scanner's logger is raised to ERROR
 * for a couple of seconds when a class is redefined and then restored; startup
 * warnings stay untouched.
 */
final class LogbackQuiet {

    private static final AtomicBoolean ACTIVE = new AtomicBoolean();
    private static volatile Object previous;

    private LogbackQuiet() {
    }

    public static void quietMyBatisScanner() {
        // The warning happens while HA re-runs the bean factories, which can
        // start before the class redefinition that tells us about the reload,
        // so a level restored after a window races it. Startup has already
        // logged its own warnings by now: keep the scanner quiet.
        if (ACTIVE.compareAndSet(false, true)) {
            try {
                previous = raiseLevel();
                Log.debug("mybatis scanner logger raised to ERROR (previous " + previous + ")");
            } catch (Throwable unavailable) {
                previous = null;
                Log.warn("cannot raise the mybatis scanner logger: " + unavailable);
            }
        }
    }

    private static Object raiseLevel() throws Exception {
        Class<?> loggerClass = Class.forName("ch.qos.logback.classic.Logger");
        Class<?> levelClass = Class.forName("ch.qos.logback.classic.Level");
        Object error = levelClass.getField("ERROR").get(null);
        Method getLogger = Class.forName("org.slf4j.LoggerFactory").getMethod("getLogger", String.class);
        Object logger = getLogger.invoke(null, "org.mybatis.spring.mapper.ClassPathMapperScanner");
        Method getLevel = loggerClass.getMethod("getLevel");
        Method setLevel = loggerClass.getMethod("setLevel", levelClass);
        Object current = getLevel.invoke(logger);
        setLevel.invoke(logger, error);
        return current;
    }

    private static Object currentLevel() {
        try {
            Class<?> loggerClass = Class.forName("ch.qos.logback.classic.Logger");
            Object logger = Class.forName("org.slf4j.LoggerFactory")
                    .getMethod("getLogger", String.class)
                    .invoke(null, "org.mybatis.spring.mapper.ClassPathMapperScanner");
            return loggerClass.getMethod("getLevel").invoke(logger);
        } catch (Throwable ignored) {
            return "?";
        }
    }

    private static void restore() {
        Object level = previous;
        previous = null;
        if (level == null) {
            return;
        }
        try {
            Class<?> loggerClass = Class.forName("ch.qos.logback.classic.Logger");
            Class<?> levelClass = Class.forName("ch.qos.logback.classic.Level");
            Method getLogger = Class.forName("org.slf4j.LoggerFactory").getMethod("getLogger", String.class);
            Object logger = getLogger.invoke(null, "org.mybatis.spring.mapper.ClassPathMapperScanner");
            loggerClass.getMethod("setLevel", levelClass).invoke(logger, level);
        } catch (Throwable ignored) {
            // leave the level alone
        }
    }
}
