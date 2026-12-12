package kia.app.navigation.capture;

import org.json.JSONObject;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Последнее значение каждого события YNK (kia.ynk.NAVI_HOOK). Потокобезопасно. */
public final class YnkHookState {
    private static final Map<String, JSONObject> LAST = new HashMap<>();
    private static final Map<String, Long> LAST_AT = new HashMap<>();
    private static final Map<String, Integer> COUNT = new HashMap<>();

    private YnkHookState() {}

    public static synchronized void put(String event, JSONObject json, long elapsedMs) {
        LAST.put(event, json);
        LAST_AT.put(event, elapsedMs);
        Integer c = COUNT.get(event);
        COUNT.put(event, c == null ? 1 : c + 1);
    }

    public static synchronized int count(String event) {
        Integer c = COUNT.get(event);
        return c == null ? 0 : c;
    }

    /** Последний JSON события или null. */
    public static synchronized JSONObject get(String event) {
        return LAST.get(event);
    }

    /** Время получения (SystemClock.elapsedRealtime) или -1. */
    public static synchronized long ageBase(String event) {
        Long v = LAST_AT.get(event);
        return v == null ? -1L : v;
    }

    /** Время последнего события любого вида (SystemClock.elapsedRealtime) или -1. */
    public static synchronized long newestAt() {
        long newest = -1L;
        for (long at : LAST_AT.values()) newest = Math.max(newest, at);
        return newest;
    }

    public static synchronized Map<String, JSONObject> snapshot() {
        return Collections.unmodifiableMap(new HashMap<>(LAST));
    }

    public static synchronized void clear() {
        LAST.clear();
        LAST_AT.clear();
        COUNT.clear();
    }
}
