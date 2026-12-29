# Keep Room, Gson, Intelligence Store & Knowledge Base data classes / enums
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.medstock.pro.data.local.entity.** { *; }
-keep class com.medstock.pro.data.model.** { *; }
-keep class com.medstock.pro.data.intelligence.** { *; }
-keep class com.medstock.pro.domain.intelligence.** { *; }
-keep class com.medstock.pro.domain.util.OcrToken { *; }
-keep class com.medstock.pro.domain.util.ParsedProductLabel { *; }
-keep class com.medstock.pro.domain.util.FieldConfidence { *; }
-keep class com.medstock.pro.data.local.AppDatabase_Impl { *; }

# Keep enums safely for Gson serialization/deserialization
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Gson safe keeps
-keep class com.google.gson.** { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# ML Kit & CameraX safe keeps (prevents R8 stripping runtime reflective callbacks)
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-keep class androidx.camera.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.camera.**

# PDFBox-Android safe keeps (optional crypto/AWT refs)
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.bouncycastle.**
-dontwarn javax.imageio.**
-dontwarn com.gemalto.jp2.**
