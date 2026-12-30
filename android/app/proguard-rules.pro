# R8 rules for the release build (shrinking, optimisation and renaming are on).
#
# Only what R8 cannot see for itself belongs here. These need no rule of ours:
#   - classes named in the manifest or in layouts (AGP generates the rules);
#   - libraries that ship their own rules: AndroidX/Compose/WorkManager, kotlinx.serialization (so the generated
#     API models keep their serializers), OkHttp, Sentry, RevenueCat, Google Mobile Ads, Credential Manager.
# If a release build crashes where debug does not, the missing rule is almost always for code reached by
# reflection or JNI: add it here and say why.

# Readable crash reports: keep line numbers, hide source file names. mapping.txt restores both
# (android/app/README.md, "Release shrinking").
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room (inside WorkManager) creates its generated database by reflection, and its own rule keeps the class only.
# Without the constructor the app crashes on start.
-keep class * extends androidx.room.RoomDatabase { void <init>(); }

# JNA (the bridge to the Rust core) ships no rules. Its native dispatch library looks up JNA's own classes,
# fields and methods by name.
-keep class com.sun.jna.** { *; }
# JNA's desktop-only helpers refer to AWT, which Android does not have.
-dontwarn java.awt.**

# UniFFI bindings (generated at build time): JNA reads the Structure fields by name, calls the callbacks by
# reflection and binds each `external fun` to the Rust symbol of the same name.
-keep class uniffi.qal_keyboard_core.** { *; }
