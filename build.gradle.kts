// Root build file for MonoScan3D — see README.md and docs/SCANNER3D.md
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    // Used only by :numera (Firebase). Declared here so every module shares one version.
    alias(libs.plugins.google.services) apply false
}
