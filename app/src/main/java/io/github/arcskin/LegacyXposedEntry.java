/*
 * ArcSkin — Legacy Xposed API 82/93 entry point (classic LSPatch / LSPosed compatibility).
 */
package io.github.arcskin;

import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class LegacyXposedEntry implements IXposedHookZygoteInit, IXposedHookLoadPackage {

    private static final String TAG = "ArcSkin";
    private static volatile String sModulePath;

    @Override
    public void initZygote(StartupParam startupParam) {
        if (startupParam != null && startupParam.modulePath != null) {
            sModulePath = startupParam.modulePath;
        }
        Log.i(TAG, "Legacy Xposed entry initZygote (modulePath=" + sModulePath + ")");
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !ArcSkinRuntime.isTargetPackage(lpparam.packageName)) return;

        ArcSkinRuntime.getInstance().start(
                "legacy-Xposed-API82",
                lpparam.packageName,
                lpparam.classLoader,
                null,
                sModulePath,
                null,
                (method, highestPriority, cb) -> {
                    int prio = highestPriority
                            ? XC_MethodHook.PRIORITY_HIGHEST
                            : XC_MethodHook.PRIORITY_LOWEST;
                    XposedBridge.hookMethod(method, new XC_MethodHook(prio) {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            cb.onAfter(param.thisObject);
                        }
                    });
                }
        );
    }
}
