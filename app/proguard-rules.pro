# R8 rules for MindPill's release build.
#
# Room, DataStore, Compose, Haze, coroutines and AndroidX ship their own consumer rules; Android
# components named in the manifest (activities, services, receivers, the widget provider, the
# accessibility service) are kept automatically by AAPT. What is left is app-specific:

# Services and the widget build their UI from code and are looked up by the system.
-keep class com.mindpill.app.service.** { *; }
-keep class com.mindpill.app.widget.** { *; }

# Enum names are persisted (DataStore keys/values, Room text columns, saved navigation state) and
# read back with valueOf(): keep the constant names stable across builds.
-keepclassmembers enum com.mindpill.app.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Room entities and DAO row types are mapped by generated code; keep their fields and names.
-keep class com.mindpill.app.data.db.** { *; }

# Readable stack traces in bug reports without shipping source names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
