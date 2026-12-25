# Keep Gson models and generic signatures
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.anixarttv.app.data.** { *; }
-keep class com.google.gson.** { *; }

# Keep OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Keep Media3
-keep class androidx.media3.** { *; }

# Keep Coil
-dontwarn coil.**

# Keep ZXing
-keep class com.google.zxing.** { *; }
