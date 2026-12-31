# junrar (full flavor) references optional classes it never loads on Android.
-dontwarn com.github.junrar.**

# Shizuku's provider is instantiated by the framework, and P1 invokes the compiled AIDL
# interfaces directly because Shizuku.newProcess is private in API 13.1.5.
-keep class rikka.shizuku.ShizukuProvider { *; }
-keep class moe.shizuku.server.** { *; }

# Jetpack PDF's error Snackbar and the choice dialogs of its forms are all that uses the old Material
# and AppCompat views, about 0.5 MB with their resources. OwnFailureMessage takes the errors before
# they get there, and the viewer leaves forms off (PdfView.isFormFillingEnabled); a viewer that turns
# them on needs dialogs of its own. The apps also leave out those libraries' keep rules.
-assumenosideeffects class com.google.android.material.snackbar.Snackbar {
    public static com.google.android.material.snackbar.Snackbar make(...) return null;
}
-assumenosideeffects class androidx.pdf.view.PdfView {
    private void showErrorInSnackbar(java.lang.Throwable);
}
-assumenosideeffects class androidx.pdf.view.FormWidgetInteractionHandler {
    private void showSingleChoiceSelectMenu(...);
    private void showMultiChoiceSelectMenu(...);
}
