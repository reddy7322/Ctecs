# Project-specific R8 / ProGuard rules for CTECS Stable Release

# Preserve line numbers and anonymized source filename for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Kotlin metadata & annotations used by Compose, Room, and coroutines
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Preserve BuildConfig fields used for dynamic version & channel reporting
-keep class com.example.BuildConfig { *; }

# Keep Room database, generated implementations, entities, and DAOs safe under R8
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# Keep AndroidManifest entry points (Activity, Services, Receivers, Widgets)
-keep public class com.example.MainActivity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.appwidget.AppWidgetProvider

# Keep WorkManager Workers constructed reflectively by WorkManager
-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep OkHttp / Okio optional runtime references quiet during R8 shrinking
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**

# Keep Google Play Services Location & CameraX reflection-safe
-keep class com.google.android.gms.location.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn androidx.camera.**

# Keep Parcelable creators & Enum valueOf/values
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep app data models safely (used across JSON serialization, Room, and updates)
-keep class com.example.model.** { *; }
-keep class com.example.update.** { *; }
-keep class com.example.survey.model.** { *; }
