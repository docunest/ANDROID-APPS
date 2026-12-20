# The page calls these through window.Host.
-keepclassmembers class com.docunest.dock.home.HomeActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
