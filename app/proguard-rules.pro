# Duet Android R8 / ProGuard rules
# Keep readable line numbers in crash reports without exposing internals.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Entry points declared in AndroidManifest.xml
-keep class app.duet.mobile.MainActivity { *; }
-keep class app.duet.mobile.PlaybackService { *; }
-keep class app.duet.mobile.downloads.DownloadService { *; }

# Room database & generated DAO/Database implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# Media3 / ExoPlayer optional modules we do not bundle
-dontwarn androidx.media3.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.checkerframework.**
-dontwarn javax.annotation.**

# DataStore & Kotlin coroutines
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}
