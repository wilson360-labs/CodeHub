# Keep names exposed to WebView JavaScript. Other members can still be optimized.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# External Echo extensions implement this API and link against its binary names.
-keep class dev.brahmkshatriya.echo.common.** { *; }

# The integrated service entry point is loaded by app_process by its class name.
-include codesu-main-dex.pro

# Preserve the API methods accessed by name by the existing integration.
-keepclassmembers class rikka.shizuku.Shizuku { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,Exceptions
