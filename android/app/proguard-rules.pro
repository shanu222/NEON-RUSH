# Methods called from the game's JavaScript.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
