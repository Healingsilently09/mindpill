# MindPill release build: R8 full mode, aggressive obfuscation and shrinking.
#
# Nothing in MindPill is kept by name except what Android itself must find:
#  - activities, services, receivers and the widget come from the manifest (AAPT keeps them);
#  - Room keeps its generated *_Impl classes, Firebase, Credential Manager and SQLCipher ship
#    their own consumer rules (SQLCipher's keep its JNI methods and native handle field).
# Everything else is renamed to short meaningless names and moved into one flat package.

# Flatten every renamed class into the root package (no package structure left to read).
-repackageclasses ''
# Let R8 widen access so it can inline, merge and move members more freely.
-allowaccessmodification

# Enum constants are stored by name (settings, timers, sync), so enum valueOf/values stay usable.
-keepclassmembers enum com.mindpill.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Strip the source file names; keep line numbers only, which are useless without the private
# mapping.txt (kept as a CI artifact, never shipped) but let a crash be traced back by us.
-keepattributes LineNumberTable
-renamesourcefileattribute ''

# Kotlin's null-check helpers embed parameter and method names as strings; remove them from the
# release bytecode so those names don't leak (behaviour is unchanged for non-null values).
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String, java.lang.String);
}

# No logging in release builds (MindPill logs nothing itself; this also silences libraries).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Credential Manager finds its Play services provider by reflection.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
