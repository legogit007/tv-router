# gomobile (gobind) generated Java classes are called from Go by JNI using
# their names, and Go calls back into Kotlin through the bound interfaces
# (tvroute.Logger, tvroute.OwnerLookup, wgprobe.Logger, phonesend.Events). Keep all of them,
# including the method names of Kotlin classes implementing those interfaces.
-keep class go.** { *; }
-keep class tvroute.** { *; }
-keep class wgprobe.** { *; }
-keep class phonesend.** { *; }
-keep class * implements go.Seq$Proxy { *; }
-keep class * implements tvroute.Logger { *; }
-keep class * implements tvroute.OwnerLookup { *; }
-keep class * implements wgprobe.Logger { *; }
-keep class * implements phonesend.Events { *; }

# Release builds: remove verbose/debug/info logcat calls (Android "Log Info
# Disclosure" guidance: use R8 to strip all levels except warning and error).
# RouterVpnService.log() is also gated by BuildConfig.DEBUG; this rule covers
# any other caller. "..." matches any argument list (ProGuard manual).
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
