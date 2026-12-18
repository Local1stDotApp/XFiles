# junrar (full flavor) references optional classes it never loads on Android.
-dontwarn com.github.junrar.**

# Shizuku's provider is instantiated by the framework, and P1 invokes the compiled AIDL
# interfaces directly because Shizuku.newProcess is private in API 13.1.5.
-keep class rikka.shizuku.ShizukuProvider { *; }
-keep class moe.shizuku.server.** { *; }
