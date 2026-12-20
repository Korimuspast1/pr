# PhoneAgent ships unminified; these rules are only a safety net for anyone who
# turns R8 back on.

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**

# Room
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keepclassmembers class * { @androidx.room.* <methods>; }

# Compose
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
