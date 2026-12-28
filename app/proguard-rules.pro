# OpenCV's native code looks these classes up by name.
-keep class org.opencv.core.** { *; }
-keep class org.opencv.dnn.Net { *; }
-keepclasseswithmembers class org.opencv.** { native <methods>; }

-dontwarn com.google.j2objc.annotations.**

# Readable stack traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
