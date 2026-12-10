package kz.bulaevo.cargo;

import android.content.Context;
import android.content.SharedPreferences;

/** Настройки клавиатуры. */
final class Prefs {
    static final String ENTER = "enter_after_scan";
    static final String CLEAR = "clear_field";
    static final String SERIES = "series";
    static final String REOPEN = "auto_reopen";
    static final String QR = "read_qr";
    static final String SOUND = "sound";
    static final String VIBRO = "vibro";
    private static final String LANG = "lang";

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("cargo", Context.MODE_PRIVATE);
    }

    boolean get(String key) {
        return sp.getBoolean(key, !QR.equals(key));
    }

    void set(String key, boolean value) {
        sp.edit().putBoolean(key, value).apply();
    }

    String lang() {
        return sp.getString(LANG, "ru");
    }

    void setLang(String lang) {
        sp.edit().putString(LANG, lang).apply();
    }
}
