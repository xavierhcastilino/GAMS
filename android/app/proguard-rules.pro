# Keep GAMS Retrofit / Gson data models intact if R8 minification is enabled
-keep class edu.git.gams.data.model.** { *; }

# Keep Gson SerializedName fields
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Retrofit & OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
