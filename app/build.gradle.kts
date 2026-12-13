plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * The APK certificate pin has to exist *before* the native build compiles
 * guard/attest.cpp. Priority:
 *   1. MONOSCAN_CERT_SHA256   (CI secret: SHA-256 of the release certificate)
 *   2. MONOSCAN_KEYSTORE      (local release build: hash the keystore's cert)
 *   3. no pin                 (debug builds: trust-on-first-use at runtime)
 */
val pinHeader = layout.projectDirectory.file(
    "src/main/cpp/guard/include/mscan_gate/pin.generated.h",
)

val generateCertPin by tasks.registering(Exec::class) {
    group = "guard"
    description = "Writes the XOR-masked APK certificate pin for libscanner_guard."
    val certSha = System.getenv("MONOSCAN_CERT_SHA256")
    val keystore = System.getenv("MONOSCAN_KEYSTORE")
    val alias = System.getenv("MONOSCAN_KEY_ALIAS")
    val storePass = System.getenv("MONOSCAN_KEYSTORE_PASSWORD")
    val python = System.getenv("PYTHON") ?: "python3"
    val root = rootProject.projectDir
    commandLine(buildList {
        add(python)
        add("tools/license_server/gen_pin.py")
        add("--out")
        add(pinHeader.asFile.absolutePath)
        if (!certSha.isNullOrBlank()) {
            add("--sha256")
            add(certSha)
        } else if (!keystore.isNullOrBlank() && !alias.isNullOrBlank() && !storePass.isNullOrBlank()) {
            add("--keystore")
            add(keystore)
            add("--alias")
            add(alias)
            add("--storepass")
            add(storePass)
        } else {
            // No pin source: keep whatever CI generated (or the committed
            // no-pin header) instead of clobbering a real pin.
            add("--keep-if-exists")
        }
    })
    workingDir(root)
    inputs.property("certSha", certSha ?: "")
    inputs.property("keystore", keystore ?: "")
    outputs.file(pinHeader)
}

android {
    namespace = "com.scanner.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.scanner.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        ndk {
            // 64-bit only. Two reasons:
            //  * the licence guard's big-number code (srp.cpp, ed25519.cpp) uses
            //    unsigned __int128, which clang does not support for 32-bit ARM;
            //  * ARCore 1.47 itself is 64-bit only, so armeabi-v7a could never
            //    run the scanner anyway.
            // x86_64 stays for emulator-based QA.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-O3", "-fvisibility=hidden")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    signingConfigs {
        create("release") {
            // Supplied by CI (repository secrets). When absent — e.g. a plain
            // local build — the release APK simply stays unsigned.
            val storePath = System.getenv("MONOSCAN_KEYSTORE")
            if (!storePath.isNullOrBlank() && file(storePath).exists()) {
                storeFile = file(storePath)
                storePassword = System.getenv("MONOSCAN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MONOSCAN_KEY_ALIAS")
                keyPassword = System.getenv("MONOSCAN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isJniDebuggable = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            isJniDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (System.getenv("MONOSCAN_KEYSTORE")?.isNotBlank() == true) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-Xjvm-default=all")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("../CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // The native guard compiles pin.generated.h, so it must be written before
    // the first CMake configure of a release build.
    tasks.configureEach {
        if (name.startsWith("configureCMake") || name.startsWith("buildCMake") ||
            name == "preBuild"
        ) {
            dependsOn(generateCertPin)
        }
    }

    ndkVersion = "27.0.12077973"

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.google.arcore)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
