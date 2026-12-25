# Keep Xposed module entry points (API 102 + Legacy API 82/93), Provider, and native JNI bridge
-keep class io.github.arcskin.ArcSkinModule { *; }
-keep class io.github.arcskin.LegacyXposedEntry { *; }
-keep class io.github.arcskin.ArcSkinRuntime { *; }
-keep class io.github.arcskin.ArcSkinProvider { *; }
-keep class io.github.arcskin.NativeBridge { *; }
-keep class io.github.arcskin.SharedConfig { *; }
-keep class io.github.arcskin.SharedConfig$* { *; }
-keep class * extends io.github.libxposed.api.XposedModule { *; }
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }
-keep class * implements de.robv.android.xposed.IXposedHookZygoteInit { *; }

-keepattributes *Annotation*, InnerClasses, Signature, Exceptions

-keepclassmembers class io.github.arcskin.** {
    public <init>(...);
    native <methods>;
}

-dontwarn io.github.libxposed.**
-dontwarn de.robv.android.xposed.**
