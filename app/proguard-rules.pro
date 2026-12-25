# Production R8 / ProGuard rules for ALO Gateway

# Preserve line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Attributes needed by Retrofit, Moshi, and Kotlin Reflection
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations

# Retrofit service interfaces
-keep interface com.example.gateway.data.remote.AloGatewayApiService { *; }
-keep interface com.example.gateway.calling.remote.AloCallingApiService { *; }
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface <1>
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface * extends <1>

# Moshi & generated adapters + DTOs
-keepclassmembers class * {
    @com.squareup.moshi.FromJson <methods>;
    @com.squareup.moshi.ToJson <methods>;
}
-keep @com.squareup.moshi.JsonClass class * { *; }
-keepclassmembers class **JsonAdapter {
    public <init>(com.squareup.moshi.Moshi);
}
-keep class com.example.gateway.data.remote.** { *; }
-keep class com.example.gateway.calling.remote.** { *; }
-keep class com.example.gateway.calling.domain.** { *; }

# Room entities and database subclasses
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# WebRTC native JNI bindings
-keep class org.webrtc.** { *; }
-keepclassmembers class org.webrtc.** { *; }

# Coroutines
-dontwarn kotlinx.coroutines.**
