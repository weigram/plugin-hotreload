package com.hotreload.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Records the classes of the most recent reload for the IDE side.
 *
 * <p>The plugin cannot see inside the JVM, so the agent leaves a small JSON
 * file in {@code .openidea/.hotreload-last-reload.json} (project root found by
 * walking up from the working directory or a watched directory to the closest
 * {@code .openidea}). {@code Hot Reload: Diagnose} shows it. Both the agent's
 * own redefinitions and the IDE debugger's (java-debug) pass through the
 * transformer that calls {@link #record}, so a Debug reload shows up too.</p>
 */
final class ReloadJournal {

    private static final Object LOCK = new Object();
    private static final Set<String> CLASSES = new LinkedHashSet<String>();
    private static volatile Path file;
    private static volatile boolean scheduled;

    private ReloadJournal() {
    }

    static void start(Iterable<Path> watched) {
        file = resolve(watched);
        Log.debug("reload journal: " + file);
    }

    /**
     * The Debug reload request the plugin writes, next to the journal. The
     * plugin cannot call into the JVM, so this file is the only channel
     * between an API 1.23 `java-classes-redefined` event and the agent.
     */
    static Path debugRequestFile() {
        Path journal = file;
        return journal == null ? null : journal.resolveSibling(".hotreload-debug-reload");
    }

    static void record(String className) {
        if (file == null) {
            return;
        }
        synchronized (LOCK) {
            CLASSES.add(className);
            scheduleFlush();
        }
    }

    private static void scheduleFlush() {
        if (scheduled) {
            return;
        }
        scheduled = true;
        Thread writer = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException stopped) {
                    return;
                }
                flush();
            }
        }, "hotreload-journal");
        writer.setDaemon(true);
        writer.start();
    }

    private static void flush() {
        List<String> classes;
        synchronized (LOCK) {
            classes = new ArrayList<String>(CLASSES);
            CLASSES.clear();
            scheduled = false;
        }
        if (classes.isEmpty()) {
            return;
        }
        StringBuilder json = new StringBuilder("{\"updatedAt\":");
        json.append(System.currentTimeMillis()).append(",\"classes\":[");
        for (int i = 0; i < classes.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append('"').append(escape(classes.get(i))).append('"');
        }
        json.append("]}");
        try {
            Path target = file;
            Files.createDirectories(target.getParent());
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.write(temp, json.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ignored) {
            // diagnostics only: never break a reload because of the journal
        }
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    private static Path resolve(Iterable<Path> watched) {
        List<Path> seeds = new ArrayList<Path>();
        String configured = System.getProperty("hotreload.projectRoot");
        if (configured != null && !configured.trim().isEmpty()) {
            return Paths.get(configured.trim()).resolve(".openidea").resolve(".hotreload-last-reload.json");
        }
        String classpath = System.getProperty("java.class.path", "");
        for (String entry : classpath.split(java.io.File.pathSeparator)) {
            if (!entry.trim().isEmpty()) {
                seeds.add(Paths.get(entry.trim()).toAbsolutePath());
            }
        }
        seeds.add(Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath());
        if (watched != null) {
            for (Path path : watched) {
                seeds.add(path.toAbsolutePath());
            }
        }
        for (Path seed : seeds) {
            for (Path current = seed; current != null; current = current.getParent()) {
                if (Files.isDirectory(current.resolve(".openidea"))) {
                    return current.resolve(".openidea").resolve(".hotreload-last-reload.json");
                }
            }
        }
        return seeds.get(0).resolve(".openidea").resolve(".hotreload-last-reload.json");
    }
}
