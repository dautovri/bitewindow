plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.dautovri.bitecurve"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.dautovri.bitecurve"
        minSdk = 29
        targetSdk = 36
        versionCode = 9
        versionName = "1.6.0"
        // The same deployed worker the iOS app uses (backend/).
        // Closed-test builds (BITECURVE_TESTER_PRO=1) unlock Pro for everyone, so testers and Play reviewers see all content.
        buildConfigField("boolean", "TESTER_PRO", (System.getenv("BITECURVE_TESTER_PRO") == "1").toString())
        buildConfigField("String", "API_BASE", "\"https://bitewindow-wx.dautov.workers.dev\"")
    }

    // Play upload key: lives outside the repo; path and password come from the environment.
    val uploadKeystore = System.getenv("BITECURVE_UPLOAD_KEYSTORE")
    signingConfigs {
        if (uploadKeystore != null) {
            create("upload") {
                storeFile = file(uploadKeystore)
                storePassword = System.getenv("BITECURVE_UPLOAD_PASSWORD")
                keyAlias = "upload"
                keyPassword = System.getenv("BITECURVE_UPLOAD_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Without the upload key (any machine but the one that publishes) a release build is
            // signed with the debug key, so it can be installed and tried. Play refuses such a build.
            signingConfig = signingConfigs.getByName(if (uploadKeystore != null) "upload" else "debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        // The water tiles are read in place, from the installed file.
        noCompress += "pack"
        localeFilters += listOf(
            "en", "ar", "bn", "ca", "cs", "da", "de", "el", "es", "b+es+419", "fi", "fr", "fr-rCA", "gu", "he", "hi", "hr", "hu", "id", "it",
            "ja", "kn", "ko", "ml", "mr", "ms", "nb", "nl", "or", "pa", "pl", "pt-rBR", "pt-rPT", "ro", "ru", "sk", "sl", "sv", "ta",
            "te", "th", "tr", "uk", "ur", "vi", "b+zh+Hans", "b+zh+Hant",
        )
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.core.ktx)
    implementation(libs.appcompat)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.maplibre)
    implementation(libs.work.runtime)
    implementation(libs.billing)
    implementation(libs.play.review)
    implementation(libs.glance.appwidget)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
