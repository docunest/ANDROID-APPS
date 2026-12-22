# The page calls these through window.Host.
-keepclassmembers class com.docunest.dock.home.HomeActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
# mapsforge: optional parts it looks for but the app doesn't ship.
-dontwarn org.mapsforge.**
-dontwarn org.xmlpull.v1.**
-dontwarn org.kxml2.**
