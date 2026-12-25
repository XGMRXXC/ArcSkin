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
import java.lang.reflect.Array;
import java.lang.reflect.Field;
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
    private static final String MODULE_PKG = "io.github.arcskin";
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
                                     String explicitModulePath,
                                     boolean enabled, String notesSrc, String trackSrc,
                                     String effectsSrc, String bgSrc, boolean dynamicBg,
                                     boolean debug, long syncRev) {
        if (loaded) return available;
        loaded = true;
        try {
            String apkPath = resolveModuleApkPath(gameContext, moduleInfo, explicitModulePath);
            if (apkPath == null || apkPath.isEmpty()) {
                Log.e(TAG, "Unable to locate ArcSkin module APK path");
                return available = false;
            }
            File apkFile = new File(apkPath);
            if (!apkFile.isFile() || !apkFile.canRead()) {
                Log.e(TAG, "Module APK is unreadable: " + apkPath);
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

            try (ZipFile zip = new ZipFile(apkFile)) {
                extractSkinPack(zip, apkFile, packDir);
                loadNativeLibrary(zip, apkFile, moduleInfo, baseDir);
            }

            packRootPath = packDir.getAbsolutePath();
            customRootPath = customDir.getAbsolutePath();
            themesRootPath = themesDir.getAbsolutePath();

            configureNative(packRootPath, customRootPath, themesRootPath,
                    enabled, notesSrc, trackSrc, effectsSrc, bgSrc, dynamicBg, debug, syncRev);
            boolean immediate = installNative();
            available = true;
            Log.i(TAG, "Native layer loaded (immediatePatch=" + immediate
                    + ", apk=" + apkPath
                    + ", packRoot=" + packRootPath
                    + ", themesRoot=" + themesRootPath + ")");
        } catch (Throwable t) {
            available = false;
            Log.e(TAG, "Failed to initialize native layer", t);
        }
        return available;
    }

    /**
     * Resolves the module APK path across all supported runtimes:
     * 1) libxposed API 102 ApplicationInfo.sourceDir
     * 2) Legacy Xposed / LSPatch StartupParam.modulePath
     * 3) PackageManager lookup for io.github.arcskin (LSPatch local mode)
     * 4) BaseDexClassLoader reflection (LSPatch embedded mode)
     */
    private static String resolveModuleApkPath(Context gameContext,
                                               ApplicationInfo moduleInfo,
                                               String explicitPath) {
        if (moduleInfo != null && isReadableFile(moduleInfo.sourceDir)) {
            return moduleInfo.sourceDir;
        }
        if (isReadableFile(explicitPath)) {
            return explicitPath;
        }
        if (gameContext != null) {
            try {
                ApplicationInfo pmInfo = gameContext.getPackageManager()
                        .getApplicationInfo(MODULE_PKG, 0);
                if (pmInfo != null && isReadableFile(pmInfo.sourceDir)) {
                    return pmInfo.sourceDir;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            ClassLoader cl = NativeBridge.class.getClassLoader();
            if (cl != null) {
                Field pathListField = findField(cl.getClass(), "pathList");
                if (pathListField != null) {
                    pathListField.setAccessible(true);
                    Object pathList = pathListField.get(cl);
                    if (pathList != null) {
                        Field dexElemsField = findField(pathList.getClass(), "dexElements");
                        if (dexElemsField != null) {
                            dexElemsField.setAccessible(true);
                            Object elems = dexElemsField.get(pathList);
                            if (elems != null && elems.getClass().isArray()) {
                                int len = Array.getLength(elems);
                                for (int i = 0; i < len; i++) {
                                    Object elem = Array.get(elems, i);
                                    if (elem == null) continue;
                                    Field pathField = findField(elem.getClass(), "path");
                                    if (pathField == null) pathField = findField(elem.getClass(), "file");
                                    if (pathField != null) {
                                        pathField.setAccessible(true);
                                        Object fObj = pathField.get(elem);
                                        if (fObj instanceof File && isReadableFile(((File) fObj).getAbsolutePath())) {
                                            return ((File) fObj).getAbsolutePath();
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "ClassLoader APK path fallback failed", t);
        }
        return null;
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    private static boolean isReadableFile(String path) {
        if (path == null || path.isEmpty()) return false;
        File f = new File(path);
        return f.isFile() && f.canRead();
    }

    /**
     * Loads libarcskin_native.so using W^X / SELinux-friendly order:
     * 1) Pre-extracted module nativeLibraryDir (zero copy)
     * 2) Direct dlopen from uncompressed APK entry (apk!/lib/arm64-v8a/libarcskin_native.so)
     * 3) Fallback extraction into game cacheDir/arcskin/
     */
    private static void loadNativeLibrary(ZipFile zip, File apkFile,
                                          ApplicationInfo moduleInfo, File baseDir) throws Exception {
        if (moduleInfo != null && moduleInfo.nativeLibraryDir != null) {
            File nativeLib = new File(moduleInfo.nativeLibraryDir, LIB_NAME);
            if (nativeLib.isFile() && nativeLib.canRead()) {
                try {
                    System.load(nativeLib.getAbsolutePath());
                    Log.i(TAG, "Loaded native lib from module nativeLibraryDir: " + nativeLib);
                    return;
                } catch (Throwable t) {
                    Log.w(TAG, "nativeLibraryDir load failed, trying direct APK load", t);
                }
            }
        }

        String apkDirect = apkFile.getAbsolutePath() + "!/" + APK_LIB_PATH;
        try {
            System.load(apkDirect);
            Log.i(TAG, "Loaded native lib directly from APK: " + apkDirect);
            return;
        } catch (Throwable t) {
            Log.i(TAG, "Direct APK native load unavailable (" + t.getMessage() + "), extracting to cacheDir");
        }

        File libFile = new File(baseDir, LIB_NAME);
        extractNativeLib(zip, apkFile, libFile);
        System.load(libFile.getAbsolutePath());
        Log.i(TAG, "Loaded native lib from extracted cache: " + libFile);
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
