package com.hotreload.agent;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The Spring application contexts the agent has seen finish refreshing. */
public final class SpringContexts {

    private static final List<WeakReference<Object>> CONTEXTS =
            Collections.synchronizedList(new ArrayList<WeakReference<Object>>());

    private SpringContexts() {
    }

    /** Called from the patched {@code AbstractApplicationContext.finishRefresh()}. */
    public static void register(Object context) {
        if (context == null) {
            return;
        }
        synchronized (CONTEXTS) {
            for (WeakReference<Object> reference : CONTEXTS) {
                if (reference.get() == context) {
                    return;
                }
            }
            CONTEXTS.add(new WeakReference<Object>(context));
        }
    }

    static List<Object> all() {
        List<Object> live = new ArrayList<Object>();
        synchronized (CONTEXTS) {
            for (java.util.Iterator<WeakReference<Object>> it = CONTEXTS.iterator(); it.hasNext(); ) {
                Object context = it.next().get();
                if (context == null) {
                    it.remove();
                } else {
                    live.add(context);
                }
            }
        }
        return live;
    }
}
