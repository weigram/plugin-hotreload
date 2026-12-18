package com.hotreload.agent;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Re-injects {@code @Value} fields after a configuration file changes.
 *
 * <p>Spring resolves {@code @Value("${…}")} when it creates a singleton, so a
 * changed {@code application.properties} leaves the old value in the field: bean
 * definitions are reprocessed, the instance is not. This walks the live beans of
 * every tracked context, resolves each placeholder against the current
 * environment and writes the new value, which is what makes an edited property
 * visible without a restart.</p>
 */
final class ValueRefresher {

    private static final Object LOCK = new Object();
    private static volatile boolean scheduled;

    private ValueRefresher() {
    }

    private static final java.util.Map<java.nio.file.Path, Long> PENDING_FILES =
            new java.util.concurrent.ConcurrentHashMap<java.nio.file.Path, Long>();

    static void schedule(java.nio.file.Path file) {
        if (file != null) {
            PENDING_FILES.put(file, Long.valueOf(System.currentTimeMillis()));
        }
        schedule();
    }

    static void schedule() {
        synchronized (LOCK) {
            if (scheduled) {
                return;
            }
            scheduled = true;
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // The IDE build copies the file first; give it a moment.
                    Thread.sleep(1200L);
                    java.util.Map<String, String> overlay = loadPending();
                    int changed = refresh(overlay);
                    Log.debug("value refresh: contexts=" + SpringContexts.all().size()
                            + " properties=" + overlay.size() + " changed=" + changed);
                    if (changed > 0) {
                        Log.info("refreshed " + changed + " @Value field(s) from the changed configuration");
                    }
                } catch (InterruptedException stopped) {
                    return;
                } catch (Throwable failure) {
                    Log.debug("cannot refresh @Value fields: " + failure);
                } finally {
                    synchronized (LOCK) {
                        scheduled = false;
                    }
                }
            }
        }, "hotreload-value-refresher");
        worker.setDaemon(true);
        worker.start();
    }

    private static java.util.Map<String, String> loadPending() {
        java.util.Map<String, String> values = new java.util.HashMap<String, String>();
        for (java.nio.file.Path file : PENDING_FILES.keySet()) {
            if (!file.getFileName().toString().endsWith(".properties")) {
                continue;
            }
            try (java.io.InputStream stream = java.nio.file.Files.newInputStream(file)) {
                java.util.Properties properties = new java.util.Properties();
                properties.load(stream);
                for (String name : properties.stringPropertyNames()) {
                    values.put(name, properties.getProperty(name));
                }
            } catch (Throwable ignored) {
                // a half-written file: try again on the next change
            }
        }
        PENDING_FILES.clear();
        return values;
    }

    private static int refresh(java.util.Map<String, String> overlay) {
        int changed = 0;
        for (Object context : SpringContexts.all()) {
            changed += refresh(context, overlay);
        }
        return changed;
    }

    private static int refresh(Object context, java.util.Map<String, String> overlay) {
        int changed = 0;
        try {
            Method beanNames = context.getClass().getMethod("getBeanDefinitionNames");
            Method getBean = context.getClass().getMethod("getBean", String.class);
            Object environment = context.getClass().getMethod("getEnvironment").invoke(context);
            Method resolve = environment.getClass().getMethod("resolvePlaceholders", String.class);
            for (Object name : (String[]) beanNames.invoke(context)) {
                Object bean;
                try {
                    bean = getBean.invoke(context, name);
                } catch (Throwable skipped) {
                    continue;
                }
                if (bean == null) {
                    continue;
                }
                changed += refreshBean(bean, environment, resolve, overlay);
            }
        } catch (Throwable unavailable) {
            Log.debug("cannot inspect the Spring context: " + unavailable);
        }
        return changed;
    }

    private static int refreshBean(Object bean, Object environment, Method resolve,
                                   java.util.Map<String, String> overlay) {
        int changed = 0;
        Class<?> type = bean.getClass();
        if (type.getName().startsWith("org.springframework.")) {
            return 0;
        }
        for (; type != null && type != Object.class; type = type.getSuperclass()) {
            Field[] fields;
            try {
                fields = type.getDeclaredFields();
            } catch (Throwable unavailable) {
                continue;
            }
            for (Field field : fields) {
                String expression = valueExpression(field);
                if (expression == null || expression.contains("#{")) {
                    continue;
                }
                try {
                    String resolved = resolveExpression(expression, overlay, resolve, environment);
                    if (resolved == null) {
                        continue;
                    }
                    Object newValue = convert(resolved, field.getType());
                    if (newValue == null) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object current = field.get(bean);
                    if (newValue.equals(current)) {
                        continue;
                    }
                    field.set(bean, newValue);
                    changed++;
                    Log.info("updated @Value " + type.getSimpleName() + "." + field.getName()
                            + " -> " + newValue);
                } catch (Throwable ignored) {
                    // a final or otherwise unwritable field
                }
            }
        }
        return changed;
    }

    private static String valueExpression(Field field) {
        try {
            for (Annotation annotation : field.getAnnotations()) {
                if ("org.springframework.beans.factory.annotation.Value"
                        .equals(annotation.annotationType().getName())) {
                    Object value = annotation.annotationType().getMethod("value").invoke(annotation);
                    return value == null ? null : String.valueOf(value);
                }
            }
        } catch (Throwable ignored) {
            // no @Value on this field
        }
        return null;
    }

    /** ${key} / ${key:default} against the reloaded files, then the Spring environment. */
    private static String resolveExpression(String expression, java.util.Map<String, String> overlay,
                                            Method resolve, Object environment) {
        StringBuilder out = new StringBuilder();
        int index = 0;
        while (index < expression.length()) {
            int start = expression.indexOf("${", index);
            if (start < 0) {
                out.append(expression, index, expression.length());
                break;
            }
            out.append(expression, index, start);
            int end = expression.indexOf('}', start + 2);
            if (end < 0) {
                out.append(expression.substring(start));
                break;
            }
            String token = expression.substring(start + 2, end);
            String key = token;
            String fallback = null;
            int colon = token.indexOf(':');
            if (colon >= 0) {
                key = token.substring(0, colon);
                fallback = token.substring(colon + 1);
            }
            String value = overlay.get(key);
            if (value == null) {
                try {
                    String fromEnv = String.valueOf(resolve.invoke(environment, "${" + key + "}"));
                    if (!fromEnv.equals("${" + key + "}")) {
                        value = fromEnv;
                    }
                } catch (Throwable ignored) {
                    // not resolvable there either
                }
            }
            out.append(value != null ? value : (fallback != null ? fallback : "${" + token + "}"));
            index = end + 1;
        }
        return out.toString();
    }

    private static Object convert(String text, Class<?> type) {
        if (type == String.class || type == Object.class) {
            return text;
        }
        if (type == int.class || type == Integer.class) {
            return Integer.valueOf(text.trim());
        }
        if (type == long.class || type == Long.class) {
            return Long.valueOf(text.trim());
        }
        if (type == boolean.class || type == Boolean.class) {
            return Boolean.valueOf(text.trim());
        }
        if (type == double.class || type == Double.class) {
            return Double.valueOf(text.trim());
        }
        return null;
    }
}
