# MediaPipe pakai JNI + protobuf, jangan di-obfuscate kalau minify dinyalakan
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
