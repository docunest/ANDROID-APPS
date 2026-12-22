# The page calls these through window.Host.
-keepclassmembers class com.docunest.dock.home.HomeActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
# Called by name from cpp/cast.c.
-keep class com.docunest.dock.home.cast.AirPlay { *; }
# mapsforge: optional parts it looks for but the app doesn't ship.
-dontwarn org.mapsforge.**
-dontwarn org.xmlpull.v1.**
-dontwarn org.kxml2.**
# BRouter: the car model is looked up by the name in the profile; its map maker and server aren't shipped.
-keep class btools.router.KinematicModel { *; }
-dontwarn btools.mapcreator.**
-dontwarn btools.server.**
-dontwarn org.openstreetmap.osmosis.**
-dontwarn com.google.protobuf.**
