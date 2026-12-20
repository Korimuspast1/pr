# Клевер использует JavascriptInterface для обмена сообщениями с оболочкой.
-keepclassmembers class dev.klever.android.KleverActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class dev.klever.android.KleverActivity$TabManager$PageBridge {
    @android.webkit.JavascriptInterface <methods>;
}
