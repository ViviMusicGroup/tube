-keep class com.vivimusic.tubex.** { *; }
-keepclassmembers class com.vivimusic.tubex.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn com.vivimusic.tubex.**

