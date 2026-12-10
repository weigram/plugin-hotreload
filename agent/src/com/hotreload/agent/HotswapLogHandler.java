package com.hotreload.agent;

import org.hotswap.agent.logging.AgentLogger;
import org.hotswap.agent.logging.AgentLoggerHandler;

/** Turns HA's structural-redefinition failures into one red English warning. */
public final class HotswapLogHandler extends AgentLoggerHandler {

    /**
     * HA chatter that repeats on every poll or every Spring context:
     * "no change, ignore reloading '<bean factory>'" and
     * "Spring plugin initialized - Spring core version '…'".
     */
    private static boolean isNoise(AgentLogger.Level level, String message) {
        if (level != AgentLogger.Level.INFO
                && level != AgentLogger.Level.DEBUG
                && level != AgentLogger.Level.TRACE) {
            return false;
        }
        String text = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
        return text.contains("no change, ignore reloading")
                || text.contains("spring plugin initialized");
    }

    private static final java.util.concurrent.atomic.AtomicBoolean MENTIONED =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * HA's Spring reload re-runs BeanDefinitionRegistryPostProcessors, and
     * mybatis-spring's MapperScannerConfigurer cannot run a second time (its
     * ApplicationContext field is null there). HA logs it as an ERROR; bean
     * definitions are unaffected, so it is reported once instead.
     */
    private static boolean isMyBatisReprocessNoise(AgentLogger.Level level, String message, Throwable throwable) {
        if (level != AgentLogger.Level.ERROR) {
            return false;
        }
        boolean named = message != null && message.contains("PostProcessorRegistrationDelegate");
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 8; depth++, current = current.getCause()) {
            boolean fromMyBatis = "org.mybatis.spring.mapper.MapperScannerConfigurer"
                    .equals(current.getClass().getName());
            StackTraceElement[] frames = current.getStackTrace();
            for (int i = 0; !fromMyBatis && frames != null && i < frames.length && i < 12; i++) {
                if (frames[i].getClassName().startsWith("org.mybatis.spring.mapper.MapperScannerConfigurer")) {
                    fromMyBatis = true;
                }
            }
            if (fromMyBatis && named) {
                return true;
            }
        }
        return false;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public void print(Class source, AgentLogger.Level level, String message,
                      Throwable throwable, Object... arguments) {
        if (isNoise(level, message)) {
            return;
        }
        if (isMyBatisReprocessNoise(level, message, throwable)) {
            if (MENTIONED.compareAndSet(false, true)) {
                Log.info("Spring reprocess: mybatis-spring 的 MapperScannerConfigurer 不能在重载时重跑"
                        + "（applicationContext 为空），已忽略；bean 定义不受影响");
            }
            return;
        }
        super.print(source, level, message, throwable, arguments);
        if (level == AgentLogger.Level.ERROR
                && UnsupportedWarning.isUnsupported(message, throwable, arguments)) {
            UnsupportedWarning.warn(details(message, arguments));
        }
    }

    private static String details(String message, Object[] arguments) {
        StringBuilder text = new StringBuilder(message == null ? "" : message);
        if (arguments != null) {
            for (Object argument : arguments) {
                int placeholder = text.indexOf("{}");
                if (placeholder >= 0) {
                    text.replace(placeholder, placeholder + 2, String.valueOf(argument));
                } else {
                    text.append(' ').append(argument);
                }
            }
        }
        return text.toString();
    }
}
