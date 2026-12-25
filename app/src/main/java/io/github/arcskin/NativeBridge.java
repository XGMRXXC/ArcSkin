package io.github.arcskin;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class NativeBridge {

    interface ThemeChangeCallback {
        void onInGameThemeChanged(boolean enabled, String themeId,
                                  String notesSrc, String trackSrc,
                                  String effectsSrc, String bgSrc,
                                  boolean dynamicBg);
    }

    private static final String TAG = "ArcSkin";
    private static final String LIB_NAME = "libarcskin_native.so";
    private static final String APK_LIB_PATH = "lib/arm64-v8a/" + LIB_NAME;
    private static final String ASSET_PREFIX = "assets/arcskin/";

    private static volatile boolean loaded;
    private static volatile boolean available;
    private static volatile String packRootPath = "";
    private static volatile String customRootPath = "";
    private static volatile String themesRootPath = "";
    private static volatile ThemeChangeCallback themeChangeCallback;

    static void setThemeChangeCallback(ThemeChangeCallback cb) {
        themeChangeCallback = cb;
    }

    /** Called from native Visual Settings toggle when the user switches themes directly inside Arcaea. */
    public static void onInGameThemeChanged(boolean enabled, String themeId,
                                            String notesSrc, String trackSrc,
                                            String effectsSrc, String bgSrc,
                                            boolean dynamicBg) {
        ThemeChangeCallback cb = themeChangeCallback;
        if (cb != null) {
            try {
                cb.onInGameThemeChanged(enabled, themeId, notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg);
            } catch (Throwable t) {
                Log.w(TAG, "onInGameThemeChanged callback failed", t);
            }
        }
    }

    static synchronized boolean load(Context gameContext, ApplicationInfo moduleInfo,
                                     boolean enabled, String notesSrc, String trackSrc,
                                     String effectsSrc, String bgSrc, boolean dynamicBg,
                                     boolean debug, long syncRev) {
        if (loaded) return available;
        loaded = true;
        try {
            if (moduleInfo == null || moduleInfo.sourceDir == null) {
                Log.e(TAG, "Module ApplicationInfo.sourceDir is null");
                return available = false;
            }
            File baseDir = new File(gameContext.getCacheDir(), "arcskin");
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                Log.e(TAG, "Failed to create cache dir: " + baseDir);
                return available = false;
            }
            File packDir = new File(baseDir, "pack");
            File customDir = new File(gameContext.getFilesDir(), "arcskin_custom");
            File themesDir = new File(gameContext.getFilesDir(), "arcskin_themes");

            File libFile = new File(baseDir, LIB_NAME);
            File apkFile = new File(moduleInfo.sourceDir);
            try (ZipFile zip = new ZipFile(apkFile)) {
                extractNativeLib(zip, apkFile, libFile);
                extractSkinPack(zip, apkFile, packDir);
            }

            packRootPath = packDir.getAbsolutePath();
            customRootPath = customDir.getAbsolutePath();
            themesRootPath = themesDir.getAbsolutePath();

            System.load(libFile.getAbsolutePath());
            configureNative(packRootPath, customRootPath, themesRootPath,
                    enabled, notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, debug, syncRev);
            boolean immediate = installNative();
            available = true;
            Log.i(TAG, "Native layer loaded (immediatePatch=" + immediate
                    + ", packRoot=" + packRootPath + ", themesRoot=" + themesRootPath + ")");
        } catch (Throwable t) {
            available = false;
            Log.e(TAG, "Failed to initialize native layer", t);
        }
        return available;
    }

    /**
     * Called from native GL thread during live hot-swap to decode PNG/JPEG bytes
     * into premultiplied RGBA_8888 pixel bytes matching targetW x targetH.
     */
    public static byte[] decodeImageToRgba(byte[] encoded, int targetW, int targetH) {
        if (encoded == null || encoded.length == 0 || targetW <= 0 || targetH <= 0) return null;
        Bitmap bmp = null;
        Bitmap scaled = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            opts.inPremultiplied = true;
            opts.inScaled = false;
            bmp = BitmapFactory.decodeByteArray(encoded, 0, encoded.length, opts);
            if (bmp == null) return null;

            Bitmap src = bmp;
            if (bmp.getConfig() != Bitmap.Config.ARGB_8888) {
                scaled = bmp.copy(Bitmap.Config.ARGB_8888, false);
                src = scaled;
            }
            if (src == null) return null;

            if (src.getWidth() != targetW || src.getHeight() != targetH) {
                Bitmap resized = Bitmap.createScaledBitmap(src, targetW, targetH, true);
                if (scaled != null && scaled != resized) scaled.recycle();
                scaled = resized;
                src = resized;
            }

            byte[] out = new byte[targetW * targetH * 4];
            src.copyPixelsToBuffer(ByteBuffer.wrap(out));
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "decodeImageToRgba failed (" + targetW + "x" + targetH + ")", t);
            return null;
        } finally {
            if (scaled != null && !scaled.isRecycled()) scaled.recycle();
            if (bmp != null && bmp != scaled && !bmp.isRecycled()) bmp.recycle();
        }
    }

    private static void extractNativeLib(ZipFile zip, File apkFile, File dst) throws Exception {
        ZipEntry entry = zip.getEntry(APK_LIB_PATH);
        if (entry == null) {
            throw new IllegalStateException("Missing " + APK_LIB_PATH + " in module APK");
        }
        String stampValue = apkFile.lastModified() + ":" + apkFile.length() + ":" + entry.getCrc();
        File stampFile = new File(dst.getParentFile(), LIB_NAME + ".stamp");
        long expected = entry.getSize();
        if (dst.exists() && expected > 0 && dst.length() == expected
                && stampFile.exists() && stampValue.equals(readSmallText(stampFile))) {
            return;
        }
        if (dst.exists() && !dst.delete()) {
            //noinspection ResultOfMethodCallIgnored
            dst.setWritable(true);
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
        }
        File tmp = new File(dst.getParentFile(), LIB_NAME + ".tmp");
        copyEntry(zip, entry, tmp);
        //noinspection ResultOfMethodCallIgnored
        tmp.setReadable(true, false);
        //noinspection ResultOfMethodCallIgnored
        tmp.setExecutable(true, false);
        if (!tmp.renameTo(dst)) {
            throw new IllegalStateException("Failed to rename " + tmp + " -> " + dst);
        }
        try (FileOutputStream fos = new FileOutputStream(stampFile)) {
            fos.write(stampValue.getBytes(StandardCharsets.UTF_8));
        }
        Log.i(TAG, "Extracted native lib (" + dst.length() + " bytes, crc=" + entry.getCrc() + ")");
    }

    private static void extractSkinPack(ZipFile zip, File apkFile, File packDir) throws Exception {
        String stampValue = apkFile.lastModified() + ":" + apkFile.length();
        File stampFile = new File(packDir, ".stamp");
        if (stampFile.exists()) {
            String existing = readSmallText(stampFile);
            if (stampValue.equals(existing)) {
                return;
            }
        }
        if (!packDir.exists() && !packDir.mkdirs()) {
            throw new IllegalStateException("Failed to create pack dir: " + packDir);
        }

        int count = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory()) continue;
            String name = entry.getName();
            if (!name.startsWith(ASSET_PREFIX)) continue;
            String rel = name.substring(ASSET_PREFIX.length());
            if (rel.isEmpty() || rel.contains("..")) continue;

            File outFile = new File(packDir, rel);
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            copyEntry(zip, entry, outFile);
            count++;
        }

        try (FileOutputStream fos = new FileOutputStream(stampFile)) {
            fos.write(stampValue.getBytes(StandardCharsets.UTF_8));
        }
        Log.i(TAG, "Extracted " + count + " skin asset(s) to " + packDir);
    }

    private static void copyEntry(ZipFile zip, ZipEntry entry, File dst) throws Exception {
        try (InputStream in = zip.getInputStream(entry);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        }
    }

    private static String readSmallText(File f) {
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line = br.readLine();
            return line != null ? line.trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    static void configure(boolean enabled, String notesSrc, String trackSrc,
                          String effectsSrc, String bgSrc, boolean dynamicBg,
                          boolean debug, long syncRev) {
        if (!available) return;
        try {
            configureNative(packRootPath, customRootPath, themesRootPath,
                    enabled, notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, debug, syncRev);
        } catch (Throwable t) {
            Log.w(TAG, "configureNative failed", t);
        }
    }

    static void setUserPresets(String presetsText) {
        if (!available) return;
        try {
            setUserPresetsNative(presetsText != null ? presetsText : "");
        } catch (Throwable t) {
            Log.w(TAG, "setUserPresetsNative failed", t);
        }
    }

    static boolean patchNow() {
        if (!available) return false;
        try {
            return patchNowNative();
        } catch (Throwable t) {
            Log.w(TAG, "patchNowNative failed", t);
            return false;
        }
    }

    private static native boolean installNative();

    private static native boolean patchNowNative();

    private static native void configureNative(
            String packRoot, String customRoot, String themesRoot,
            boolean enabled, String notesSrc, String trackSrc,
            String effectsSrc, String bgSrc, boolean dynamicBg,
            boolean debug, long syncRev);

    private static native void setUserPresetsNative(String presetsText);

    private static native void triggerHotSwapNative();

    private static native boolean isHookedNative();

    private static native long replacedCountNative();

    private static native long hotSwapCountNative();

    private NativeBridge() {
    }
}
