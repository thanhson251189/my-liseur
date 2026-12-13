# Keep app class and method names plus line numbers so opt-in JVM crash
# reports can be retraced in both builds.
-keepattributes SourceFile,LineNumberTable
-keep,allowshrinking,allowoptimization class com.chmouel.liseur.** { *; }

# Fork hook (MY_CHANGES.md): ONNX Runtime's native library constructs and
# calls ai.onnxruntime classes through JNI by name, and R8 full mode strips
# members no Java caller references (the AAR only keeps telemetry), so a
# release build crashed the first time MoxhiMT ran a model. Microsoft's
# guidance for minified apps: keep the API whole.
-keep class ai.onnxruntime.** { *; }
