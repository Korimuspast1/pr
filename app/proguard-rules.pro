# JNI entry points are looked up by fully-qualified name.
-keep class com.scanner.app.nativebridge.** { *; }
# ---------------------------------------------------------------------------
# Licence guard
# ---------------------------------------------------------------------------
# The .so resolves com.scanner.app.security.GuardNative by fully-qualified
# name, so the class and its native declarations must survive R8 verbatim.
-keep class com.scanner.app.security.GuardNative { *; }
-keepclasseswithmembers,allowoptimization class com.scanner.app.security.** {
    native <methods>;
}

# Everything else in `security` is aggressively shrunk and renamed: R8 removes
# whole classes when they become unreachable through the licence gate, and the
# surviving members get short names that no longer describe their role. This is
# what stops a re-tooled "patch the isPro flag" workflow — there is no
# self-describing symbol left to target.
-allowaccessmodification
-adaptclassstrings
-overloadaggressively

# Keep the public surface the UI binds to by name.
-keep enum com.scanner.app.security.GuardResult { *; }
-keep class com.scanner.app.security.LicenseState { *; }
-keep class com.scanner.app.security.CertificatePinning { public *; }

# UI licence screen: reachable only through the navigation graph, so let R8
# inline/rename it but keep the composable entry points that Compose looks up.
-keep,allowobfuscation,allowshrinking class com.scanner.app.ui.license.** { *; }

# Do not leak the guard's internals through stack traces: crash reports keep
# line numbers (useful for real bugs) but not method/parameter metadata.
-renamesourcefileattribute SourceFile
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
