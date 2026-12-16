# junrar (full flavor) references optional classes it never loads on Android.
-dontwarn com.github.junrar.**

# Shizuku's provider is instantiated by the framework, and P1 invokes the compiled AIDL
# interfaces directly because Shizuku.newProcess is private in API 13.1.5.
-keep class rikka.shizuku.ShizukuProvider { *; }
-keep class moe.shizuku.server.** { *; }

# protobuf's reflection looks up the accessors of a message by name, and R8 renames or removes them.
# No rule keeps them: the rules below cut the two places where AabConverter's use of bundletool needs
# it, JsonFormat and stripSourceReferences. Only an error text that prints a whole message still runs
# into it, and then names the missing method instead.
-dontwarn app.local1st.files.vendor.**

# bundletool's embedded R8 is stripped from the shaded jar; D8DexMerger keeps referencing it.
-dontwarn shadow.bundletool.com.android.tools.r8.**

# bundletool paths AabConverter never takes: it builds for one device or universally, from an app
# bundle, on API 26 and later, and reads back the APK set it has just written. These rules hold for
# bundletool 1.18.3; check them again when it is updated, since a wrong one fails only at run time.
-assumevalues class com.android.tools.build.bundletool.commands.BuildApksCommand {
    boolean shouldGenerateSdkRuntimeVariant(...) return false;
    boolean getGenerateOnlyForConnectedDevice() return false;
    boolean getLocalTestingMode() return false;
    boolean getVerbose() return false;
    boolean getFuseOnlyDeviceMatchingModules() return false;
}
-assumevalues class com.android.tools.build.bundletool.commands.BuildApksManager$ApksToGenerate {
    boolean generateInstantApks() return false;
    boolean generateStandaloneApks() return false;
    boolean generateSystemApks() return false;
    boolean generateArchivedApks() return false;
}
-assumevalues class com.android.tools.build.bundletool.commands.ExtractApksCommand {
    boolean getIncludeMetadata() return false;
    boolean getInstant() return false;
}
-assumevalues class com.android.tools.build.bundletool.model.AppBundle {
    boolean isApex() return false;
    boolean isAssetOnly() return false;
}
-assumevalues class com.android.tools.build.bundletool.model.ModuleSplit {
    boolean isApex() return false;
}
-assumevalues class com.android.tools.build.bundletool.splitters.ApkGenerationConfiguration {
    boolean isForInstantAppVariants() return false;
}
# Android's SDK runtime: AabConverter refuses a bundle that needs SDKs from it.
-assumevalues class com.android.bundle.Targeting$SdkRuntimeTargeting {
    boolean getRequiresSdkRuntime() return false;
}
# JAR (v1) signatures are for devices below API 24. R8 drops the annotations that apksig needs to
# write them, so asking for one, as bundletool does for every APK without a minSdk of 24 or more,
# made the whole conversion fail.
-assumevalues class com.android.tools.build.bundletool.model.ApksigSigningConfiguration {
    boolean getV1SigningEnabled() return false;
}
-assumevalues class com.android.tools.build.bundletool.model.DefaultSigningConfigurationProvider {
    boolean shouldSignWithV1(...) return false;
    boolean shouldSignWithV3Rotation(...) return false;
}
# bundletool validates a bundle when it builds it, so this would only catch files edited by hand.
-assumenosideeffects class com.android.tools.build.bundletool.validation.AppBundleValidator {
    void validateFile(...);
    void validate(...);
    void validateBundleWithSdkModules(...);
    com.android.tools.build.bundletool.validation.AppBundleValidator create(...);
}
# JSON inputs (a JSON table of contents, a device group config): AabConverter's APK set has a
# binary table of contents, and the config only describes groups the device spec never names.
-assumenosideeffects class app.local1st.files.vendor.protobuf.util.JsonFormat$Parser {
    void merge(...);
}
# Only blanks out where in the developer's sources a resource came from, which the conversion to
# resources.arsc never reads.
-assumenosideeffects class com.android.tools.build.bundletool.mergers.ResourceTableMerger {
    void stripSourceReferences(...);
}
