# JNI entry points are looked up by fully-qualified name.
-keep class com.scanner.app.nativebridge.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# ARCore uses reflection for optional extensions.
-keep class com.google.ar.core.** { *; }
-dontwarn com.google.ar.core.**

# Room / DataStore
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keepclassmembers class * { @androidx.room.* <methods>; }

# Kotlin metadata used by Compose runtime reflection-free lookups.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
