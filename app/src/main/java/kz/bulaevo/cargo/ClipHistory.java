package kz.bulaevo.cargo;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Список для быстрой вставки: скопированное (хранится 3 часа) и отсканированные коды. */
final class ClipHistory {
    static final int MAX = 30;
    static final long CLIP_TTL_MS = 3L * 60 * 60 * 1000;

    static final class Item {
        final String text;
        final boolean scanned;
        final long time;

        Item(String text, boolean scanned, long time) {
            this.text = text;
            this.scanned = scanned;
            this.time = time;
        }
    }

    private final SharedPreferences sp;
    private final List<Item> items = new ArrayList<>();

    ClipHistory(Context c) {
        sp = c.getSharedPreferences("cargo_history", Context.MODE_PRIVATE);
        load();
    }

    synchronized List<Item> items() {
        expire();
        return Collections.unmodifiableList(new ArrayList<>(items));
    }

    synchronized void add(String raw, boolean scanned) {
        if (raw == null) return;
        String t = raw.trim();
        if (t.isEmpty() || t.length() > 500) return;
        if (!items.isEmpty() && items.get(0).text.equals(t) && (items.get(0).scanned || !scanned)) return;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).text.equals(t)) {
                scanned = scanned || items.get(i).scanned;
                items.remove(i);
            }
        }
        items.add(0, new Item(t, scanned, System.currentTimeMillis()));
        while (items.size() > MAX) items.remove(items.size() - 1);
        save();
    }

    synchronized void clear() {
        items.clear();
        save();
    }

    private void expire() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            Item it = items.get(i);
            if (!it.scanned && now - it.time > CLIP_TTL_MS) {
                items.remove(i);
                changed = true;
            }
        }
        if (changed) save();
    }

    private void load() {
        try {
            JSONArray a = new JSONArray(sp.getString("items", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                items.add(new Item(o.getString("t"), o.optBoolean("s"), o.optLong("w")));
            }
        } catch (Exception ignored) {
            items.clear();
        }
    }

    private void save() {
        try {
            JSONArray a = new JSONArray();
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("t", it.text);
                o.put("s", it.scanned);
                o.put("w", it.time);
                a.put(o);
            }
            sp.edit().putString("items", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }
}
