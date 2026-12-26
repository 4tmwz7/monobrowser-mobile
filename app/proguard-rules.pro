

# adblock: JNI entry points + JS bridge (names looked up by the native library / WebView)
-keepclasseswithmembers class com.voluene.monobrowser.adblock.NativeAdblock { native <methods>; }
-keepclassmembers class com.voluene.monobrowser.adblock.RustAdBlocker$Bridge { @android.webkit.JavascriptInterface <methods>; }
# blob: downloads: JS bridge (method names are called from page scripts)
-keepclassmembers class com.voluene.monobrowser.browser.DownloadController$BlobBridge { @android.webkit.JavascriptInterface <methods>; }
# Release builds drop debug / verbose logging (and the work of building the messages).
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
# Media in pages: JS bridge (method names are called from page scripts)
-keepclassmembers class com.voluene.monobrowser.browser.MediaController$MediaBridge { @android.webkit.JavascriptInterface <methods>; }
# Userscripts: JS bridge (method names are called from page scripts)
-keepclassmembers class com.voluene.monobrowser.browser.UserscriptBridge$Values { @android.webkit.JavascriptInterface <methods>; }
# Page cost: JS bridge (method names are called from page scripts)
-keepclassmembers class com.voluene.monobrowser.browser.PageCostController$CostBridge { @android.webkit.JavascriptInterface <methods>; }
# ML Kit (on-device AI): component registrars are created by reflection (no-arg constructor) at startup
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
