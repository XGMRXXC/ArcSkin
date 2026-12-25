# Keep Xposed module entry point and native JNI bridge
-keep class io.github.arcskin.ArcSkinModule { *; }
-keep class io.github.arcskin.NativeBridge { *; }
-keep class * extends io.github.libxposed.api.XposedModule { *; }

-keepattributes *Annotation*, InnerClasses, Signature, Exceptions

-keepclassmembers class io.github.arcskin.** {
    public <init>(...);
    native <methods>;
}

-dontwarn io.github.libxposed.**
