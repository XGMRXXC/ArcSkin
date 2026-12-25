/*
 * ArcSkin — Modern libxposed API 102 entry point (LSPosed v2 / Vector LSPatch).
 */
package io.github.arcskin;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

public final class ArcSkinModule extends XposedModule {

    private static final String TAG = "ArcSkin";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Log.i(TAG, "API 102 module loaded in " + param.getProcessName());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (!ArcSkinRuntime.isTargetPackage(pkg)) return;

        ApplicationInfo modInfo = null;
        try {
            modInfo = getModuleApplicationInfo();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to get module ApplicationInfo", t);
        }

        SharedPreferences remote = null;
        try {
            remote = getRemotePreferences(Prefs.FILE);
        } catch (Throwable t) {
            Log.w(TAG, "Remote preferences unavailable, using provider/shared cfg", t);
        }

        String modPath = modInfo != null ? modInfo.sourceDir : null;
        ArcSkinRuntime.getInstance().start(
                "libxposed-API102",
                pkg,
                param.getClassLoader(),
                modInfo,
                modPath,
                remote,
                (method, highestPriority, cb) -> {
                    int prio = highestPriority
                            ? XposedInterface.PRIORITY_HIGHEST
                            : XposedInterface.PRIORITY_LOWEST;
                    hook(method).setPriority(prio).intercept(chain -> {
                        Object ret = chain.proceed();
                        cb.onAfter(chain.getThisObject());
                        return ret;
                    });
                }
        );
    }
}
