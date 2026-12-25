/*
 * ArcSkinRuntime — Shared runtime engine invoked by both:
 *   - ArcSkinModule (libxposed API 102, LSPosed v2 / modern LSPatch)
 *   - LegacyXposedEntry (Xposed API 82/93, classic LSPatch / LSPosed)
 *
 * Fully supports rootless operation via ContentProvider + Broadcast + in-game persistence.
 */
package io.github.arcskin;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

final class ArcSkinRuntime {

    interface AfterCallback {
        void onAfter(Object thisObject);
    }

    interface MethodHooker {
        void hookAfter(Method method, boolean highestPriority, AfterCallback cb);
    }

    private static final String TAG = "ArcSkin";
    static final String PKG_ARC = "moe.low.arc";
    static final String PKG_DARK = "moe.low.arcdark";

    private static final ArcSkinRuntime INSTANCE = new ArcSkinRuntime();

    static ArcSkinRuntime getInstance() {
        return INSTANCE;
    }

    static boolean isTargetPackage(String pkg) {
        return PKG_ARC.equals(pkg) || PKG_DARK.equals(pkg);
    }

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean engineReady = new AtomicBoolean(false);

    private SharedPreferences remote;
    private ApplicationInfo moduleInfo;
    private String moduleApkPath;
    private BroadcastReceiver configReceiver;

    private volatile boolean enabled = Prefs.DEFAULT_ENABLED;
    private volatile String activeThemeId = Prefs.DEFAULT_THEME_ID;
    private volatile String notesSrc = Prefs.DEFAULT_NOTES_SRC;
    private volatile String trackSrc = Prefs.DEFAULT_TRACK_SRC;
    private volatile String effectsSrc = Prefs.DEFAULT_EFFECTS_SRC;
    private volatile String bgSrc = Prefs.DEFAULT_BG_SRC;
    private volatile boolean dynamicBg = Prefs.DEFAULT_DYNAMIC_BG;
    private volatile boolean debug = Prefs.DEFAULT_DEBUG;
    private volatile long syncRev = 0L;
    private volatile long lastCfgMtime = 0L;
    private volatile long lastPresetsMtime = 0L;
    private volatile String lastBundleStamp = "";
    private volatile int providerFailCount = 0;

    private ArcSkinRuntime() {
    }

    void start(String runtimeTag, String pkg, ClassLoader cl,
               ApplicationInfo modInfo, String modPath,
               SharedPreferences remotePrefs, MethodHooker hooker) {
        if (!isTargetPackage(pkg)) return;
        if (!started.compareAndSet(false, true)) return;

        this.moduleInfo = modInfo;
        this.moduleApkPath = modPath;
        this.remote = remotePrefs;

        if (remote != null) {
            try {
                readRemotePrefs();
                remote.registerOnSharedPreferenceChangeListener((sp, key) -> {
                    readRemotePrefs();
                    pushConfig();
                });
            } catch (Throwable t) {
                Log.w(TAG, "Remote preferences listener unavailable, using provider/shared cfg", t);
            }
        }

        NativeBridge.setThemeChangeCallback((newEnabled, newThemeId, newNotes, newTrack, newEffects, newBg, newDynBg) -> {
            enabled = newEnabled;
            if (newThemeId != null && !newThemeId.isEmpty()) activeThemeId = newThemeId;
            if (newNotes != null && !newNotes.isEmpty()) notesSrc = newNotes;
            if (newTrack != null && !newTrack.isEmpty()) trackSrc = newTrack;
            if (newEffects != null && !newEffects.isEmpty()) effectsSrc = newEffects;
            if (newBg != null && !newBg.isEmpty()) bgSrc = newBg;
            dynamicBg = newDynBg;
            Application app = currentApplication();
            if (app != null) {
                SharedConfig.Snapshot snap = new SharedConfig.Snapshot();
                snap.enabled = enabled;
                snap.activeThemeId = activeThemeId;
                snap.notesSrc = notesSrc;
                snap.trackSrc = trackSrc;
                snap.effectsSrc = effectsSrc;
                snap.bgSrc = bgSrc;
                snap.dynamicBg = dynamicBg;
                snap.debug = debug;
                snap.syncRev = System.currentTimeMillis();
                syncRev = snap.syncRev;
                long m = SharedConfig.writeLocalInGame(app, snap);
                if (m > 0) lastCfgMtime = m;
            }
            Log.i(TAG, "Persisted native Visual Settings theme: enabled=" + enabled
                    + " theme=" + activeThemeId + " notes=" + notesSrc + " bg=" + bgSrc);
        });

        hookApplicationCreate(hooker);
        hookCocosNativeLoad(cl, hooker);

        Thread watchdog = new Thread(this::watchdogLoop, "ArcSkin-Watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        Log.i(TAG, "ArcSkin armed via " + runtimeTag + " for " + pkg
                + " (modulePath=" + (modPath != null ? modPath : (modInfo != null ? modInfo.sourceDir : "auto")) + ")");
    }

    private void hookApplicationCreate(MethodHooker hooker) {
        if (hooker == null) return;
        try {
            Method onCreate = Application.class.getDeclaredMethod("onCreate");
            hooker.hookAfter(onCreate, true, self -> {
                if (self instanceof Application) {
                    setupNative((Application) self);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Failed to hook Application.onCreate (watchdog will handle init)", t);
        }
    }

    private void hookCocosNativeLoad(ClassLoader cl, MethodHooker hooker) {
        if (cl == null || hooker == null) return;
        try {
            Class<?> cls = cl.loadClass("org.cocos2dx.lib.Cocos2dxActivity");
            Method m = cls.getDeclaredMethod("onLoadNativeLibraries");
            m.setAccessible(true);
            hooker.hookAfter(m, false, self -> {
                Application app = currentApplication();
                if (app != null) {
                    setupNative(app);
                }
                boolean ok = NativeBridge.patchNow();
                Log.i(TAG, "Post-onLoadNativeLibraries patchNow=" + ok);
            });
        } catch (Throwable t) {
            Log.i(TAG, "Cocos2dxActivity.onLoadNativeLibraries not hooked (watcher active): " + t.getMessage());
        }
    }

    private void setupNative(Application app) {
        if (!engineReady.compareAndSet(false, true)) return;
        lastBundleStamp = SharedConfig.readLocalBundleStamp(app);
        // Rootless cold-start pull from ArcSkinProvider (no su needed)
        pullFromProviderSafe(app);
        pullSharedConfig(app);
        registerConfigReceiver(app);
        NativeBridge.load(app, moduleInfo, moduleApkPath, enabled, notesSrc, trackSrc, effectsSrc,
                bgSrc, dynamicBg, debug, syncRev);
        pullUserPresets(app, true);
        NativeBridge.patchNow();
    }

    private void watchdogLoop() {
        int ticks = 0;
        while (true) {
            try {
                Thread.sleep(engineReady.get() ? 1000L : 150L);
            } catch (InterruptedException e) {
                return;
            }
            try {
                Application app = currentApplication();
                if (app == null) continue;
                if (!engineReady.get()) {
                    setupNative(app);
                } else {
                    ticks++;
                    // Periodically check rootless ContentProvider (backs off if unavailable/embedded-only)
                    int pollInterval = providerFailCount >= 3 ? 15 : 3;
                    if (ticks % pollInterval == 0) {
                        pullFromProviderSafe(app);
                    }
                    pullSharedConfig(app);
                    pullUserPresets(app, false);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void pullFromProviderSafe(Application app) {
        try {
            SharedConfig.ProviderPullResult res =
                    SharedConfig.pullFromProvider(app, syncRev, lastBundleStamp);
            if (res == null) {
                if (providerFailCount < 10) providerFailCount++;
                return;
            }
            providerFailCount = 0;
            if (res.bundleStamp != null && !res.bundleStamp.isEmpty()) {
                lastBundleStamp = res.bundleStamp;
            }
            if (res.presetsUpdated) {
                pullUserPresets(app, true);
            }
            if (res.configUpdated) {
                pullSharedConfig(app);
            }
        } catch (Throwable ignored) {
            if (providerFailCount < 10) providerFailCount++;
        }
    }

    private void pullUserPresets(Application app, boolean force) {
        long m = SharedConfig.presetsModifiedAfter(app, force ? -1L : lastPresetsMtime);
        if (!force && m < 0) return;
        if (m > 0) lastPresetsMtime = m;
        String text = SharedConfig.readPresetsText(app);
        NativeBridge.setUserPresets(text);
    }

    private void registerConfigReceiver(Application app) {
        if (configReceiver != null) return;
        try {
            configReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null || !Prefs.ACTION_CONFIG.equals(intent.getAction())) return;
                    // Unpack any updated custom theme ZIP & persist locally BEFORE triggering hot-swap
                    String newStamp = SharedConfig.applyBroadcastPayload(app, intent, lastBundleStamp);
                    if (newStamp != null && !newStamp.isEmpty()) {
                        lastBundleStamp = newStamp;
                    }
                    long mCfg = SharedConfig.modifiedAfter(app, -1L);
                    if (mCfg > 0) lastCfgMtime = mCfg;
                    pullUserPresets(app, true);

                    enabled = intent.getBooleanExtra(Prefs.KEY_ENABLED, enabled);
                    String tid = intent.getStringExtra(Prefs.KEY_THEME_ID);
                    if (tid != null && !tid.isEmpty()) activeThemeId = tid;
                    String ns = intent.getStringExtra(Prefs.KEY_NOTES_SRC);
                    if (ns != null && !ns.isEmpty()) notesSrc = ns;
                    String ts = intent.getStringExtra(Prefs.KEY_TRACK_SRC);
                    if (ts != null && !ts.isEmpty()) trackSrc = ts;
                    String es = intent.getStringExtra(Prefs.KEY_EFFECTS_SRC);
                    if (es != null && !es.isEmpty()) effectsSrc = es;
                    String bs = intent.getStringExtra(Prefs.KEY_BG_SRC);
                    if (bs != null && !bs.isEmpty()) bgSrc = bs;
                    dynamicBg = intent.getBooleanExtra(Prefs.KEY_DYNAMIC_BG, dynamicBg);
                    debug = intent.getBooleanExtra(Prefs.KEY_DEBUG, debug);
                    syncRev = intent.getLongExtra(Prefs.KEY_SYNC_REV, syncRev);
                    pushConfig();
                    Log.i(TAG, "Live broadcast theme applied: theme=" + activeThemeId
                            + " notes=" + notesSrc + " track=" + trackSrc
                            + " effects=" + effectsSrc + " bg=" + bgSrc + " dynBg=" + dynamicBg);
                }
            };
            IntentFilter filter = new IntentFilter(Prefs.ACTION_CONFIG);
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(configReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                app.registerReceiver(configReceiver, filter);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to register config receiver", t);
        }
    }

    private void readRemotePrefs() {
        if (remote == null) return;
        enabled = Prefs.getBool(remote, Prefs.KEY_ENABLED, enabled);
        activeThemeId = Prefs.getStr(remote, Prefs.KEY_THEME_ID, activeThemeId);
        notesSrc = Prefs.getStr(remote, Prefs.KEY_NOTES_SRC, notesSrc);
        trackSrc = Prefs.getStr(remote, Prefs.KEY_TRACK_SRC, trackSrc);
        effectsSrc = Prefs.getStr(remote, Prefs.KEY_EFFECTS_SRC, effectsSrc);
        bgSrc = Prefs.getStr(remote, Prefs.KEY_BG_SRC, bgSrc);
        dynamicBg = Prefs.getBool(remote, Prefs.KEY_DYNAMIC_BG, dynamicBg);
        debug = Prefs.getBool(remote, Prefs.KEY_DEBUG, debug);
        syncRev = Prefs.getLong(remote, Prefs.KEY_SYNC_REV, syncRev);
    }

    private void pullSharedConfig(Application app) {
        long m = SharedConfig.modifiedAfter(app, lastCfgMtime);
        if (m < 0) return;
        SharedConfig.Snapshot snap = SharedConfig.read(app);
        if (snap == null) return;
        lastCfgMtime = m;
        enabled = snap.enabled;
        activeThemeId = snap.activeThemeId;
        notesSrc = snap.notesSrc;
        trackSrc = snap.trackSrc;
        effectsSrc = snap.effectsSrc;
        bgSrc = snap.bgSrc;
        dynamicBg = snap.dynamicBg;
        debug = snap.debug;
        syncRev = snap.syncRev;
        pushConfig();
        Log.i(TAG, "Synced shared config: " + snap.describe());
    }

    private void pushConfig() {
        NativeBridge.configure(enabled, notesSrc, trackSrc, effectsSrc, bgSrc,
                dynamicBg, debug, syncRev);
    }

    private Application currentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getMethod("currentApplication");
            return (Application) m.invoke(null);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
