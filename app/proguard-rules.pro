# Keep MariaRay services, entities, and kotlinx.serialization models for R8 release minification
-keep class com.mariaray.app.MariaRayApplication { *; }
-keep class com.mariaray.app.MariaVpnService { *; }
-keep class com.mariaray.app.FilterService { *; }
-keep class com.mariaray.app.BuildConfig { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.mariaray.app.**$$serializer { *; }
-keepclassmembers class com.mariaray.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.mariaray.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities & database
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# OkHttp / Conscrypt / Platform warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn com.google.zxing.**

# Native JNI tunnel bridge (hev-socks5-tunnel)
-keep class org.amnezia.awg.hevtunnel.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
