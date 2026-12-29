# BUBBLY ProGuard / R8 Rules

# Keep line numbers for crash diagnostics while shrinking/obfuscating.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Sherpa-ONNX JNI bridge & configs
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# MediaPipe Tasks
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.app.assistant.**$$serializer { *; }
-keepclassmembers class com.app.assistant.** {
    *** Companion;
}

# Room entities, DAOs, and TypeConverters
-keep class com.app.assistant.db.** { *; }

# Serialized domain/LLM/model classes
-keep class com.app.assistant.domain.** { *; }
-keep class com.app.assistant.llm.** { *; }
-keep class com.app.assistant.model.** { *; }

# AndroidX Biometric & Security Crypto
-keep class androidx.biometric.** { *; }
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.crypto.tink.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Apache Commons Compress (safe tar.bz2 extraction)
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.**
-dontwarn javax.annotation.**
-dontwarn java.nio.file.**

# Reflection check for optional ONNX Runtime Java API in RuntimeAasistPadEngine
-dontwarn ai.onnxruntime.**
