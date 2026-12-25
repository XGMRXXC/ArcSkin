package io.github.arcskin;

import android.content.SharedPreferences;

public final class Prefs {

    public static final String FILE = "arcskin_prefs";
    public static final String ACTION_CONFIG = "io.github.arcskin.ACTION_CONFIG";

    // Rootless ContentProvider IPC (works on LSPatch & LSPosed without su)
    public static final String PROVIDER_AUTHORITY = "io.github.arcskin.provider";
    public static final String PROVIDER_URI = "content://" + PROVIDER_AUTHORITY;
    public static final String BUNDLE_URI = PROVIDER_URI + "/themes_bundle.zip";
    public static final String METHOD_GET_STATE = "get_state";
    public static final String EXTRA_CONFIG_TEXT = "config_text";
    public static final String EXTRA_PRESETS_TEXT = "presets_text";
    public static final String EXTRA_BUNDLE_STAMP = "bundle_stamp";
    public static final String EXTRA_BUNDLE_URI = "bundle_uri";

    // Built-in slot source identifiers
    public static final String SRC_MINIMAL = "minimal";
    public static final String SRC_OFFICIAL_DARK = "official_dark";
    public static final String SRC_OFFICIAL_LIGHT = "official_light";
    public static final String SRC_VANILLA = "vanilla";
    public static final String SRC_CUSTOM_PREFIX = "custom:";

    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_THEME_ID = "active_theme_id";
    public static final String KEY_NOTES_SRC = "notes_src";
    public static final String KEY_TRACK_SRC = "track_src";
    public static final String KEY_EFFECTS_SRC = "effects_src";
    public static final String KEY_BG_SRC = "bg_src";
    public static final String KEY_DYNAMIC_BG = "dynamic_bg";
    public static final String KEY_DEBUG = "debug";
    public static final String KEY_SYNC_REV = "sync_rev";

    // Legacy v1 boolean keys (read fallback only)
    public static final String KEY_NOTES = "notes";
    public static final String KEY_TRACK = "track";
    public static final String KEY_EFFECTS = "effects";
    public static final String KEY_BG = "bg";

    public static final boolean DEFAULT_ENABLED = true;
    public static final String DEFAULT_THEME_ID = SRC_MINIMAL;
    public static final String DEFAULT_NOTES_SRC = SRC_MINIMAL;
    public static final String DEFAULT_TRACK_SRC = SRC_MINIMAL;
    public static final String DEFAULT_EFFECTS_SRC = SRC_MINIMAL;
    public static final String DEFAULT_BG_SRC = SRC_MINIMAL;
    public static final boolean DEFAULT_DYNAMIC_BG = true;
    public static final boolean DEFAULT_DEBUG = false;

    public static boolean getBool(SharedPreferences sp, String key, boolean def) {
        if (sp == null) return def;
        try {
            return sp.getBoolean(key, def);
        } catch (Throwable ignored) {
            return def;
        }
    }

    public static String getStr(SharedPreferences sp, String key, String def) {
        if (sp == null) return def;
        try {
            String v = sp.getString(key, def);
            return (v != null && !v.isEmpty()) ? v : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    public static long getLong(SharedPreferences sp, String key, long def) {
        if (sp == null) return def;
        try {
            return sp.getLong(key, def);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private Prefs() {
    }
}
