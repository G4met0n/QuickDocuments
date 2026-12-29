# Keep Tesseract4Android JNI classes and callbacks
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

# Keep PdfBox-Android glyphlist and font resources
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.bouncycastle.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**

# Keep model enums serialized by name in Room & DataStore
-keepclassmembers enum com.meatproxy.quickdocuments.core.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep ONNX Runtime JNI bridge classes for DocAligner neural document detector
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
