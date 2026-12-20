# Клевер общается с оболочкой через JavascriptInterface.
-keepclassmembers class dev.klever.android.KleverActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class dev.klever.android.TabManager$PageBridge {
    @android.webkit.JavascriptInterface <methods>;
}
