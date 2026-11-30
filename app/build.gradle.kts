import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// The private key and credentials are kept outside the repository.
val explicitSigningDirectory = providers.environmentVariable("PLAYTV_SIGNING_DIR").orNull
val signingDirectory = file(providers.environmentVariable("PLAYTV_SIGNING_DIR")
    .orElse("${System.getProperty("user.home")}/.android/playtv-signing").get())
val useProjectDebugSigning = explicitSigningDirectory != null ||
    signingDirectory.resolve("playtv.p12").exists() || signingDirectory.resolve("signing.properties").exists()
val signingProperties = Properties().apply {
    val propertiesFile = signingDirectory.resolve("signing.properties")
    if (propertiesFile.isFile) propertiesFile.inputStream().use { load(it) }
}

android {
    namespace = "com.ai.playtv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ai.playtv"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("boolean", "TEST_MODE", providers.systemProperty("Test")
            .map { it.equals("true", ignoreCase = true) }.orElse(false).get().toString())
        // Only set for an explicitly selected SDK candidate that handles this sample.
        buildConfigField("boolean", "TEST_WEBM_CANDIDATE", providers.gradleProperty("testWebmCandidate")
            .map { it.equals("true", ignoreCase = true) }.orElse(false).get().toString())
    }
    buildFeatures { viewBinding = true; buildConfig = true }
    // The current player screens are shared with debug until they become the main source set.
    sourceSets["release"].apply {
        java.srcDir("src/debug/java")
        res.srcDir("src/debug/res")
        manifest.srcFile("src/debug/AndroidManifest.xml")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        create("playtv") {
            storeFile = signingDirectory.resolve("playtv.p12")
            storeType = "PKCS12"
            storePassword = signingProperties.getProperty("storePassword")
            keyAlias = signingProperties.getProperty("keyAlias")
            keyPassword = signingProperties.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            if (useProjectDebugSigning) signingConfig = signingConfigs.getByName("playtv")
        }
        release {
            signingConfig = signingConfigs.getByName("playtv")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":base"))
    implementation(project(":model"))
    implementation(project(":support"))
    implementation(libs.gson)
    implementation(libs.playback.android)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.leanback)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.material)
    // QR code for the debug "Add source" page (phone hand-off); not shipped in release.
    debugImplementation(libs.zxing.core)
    testImplementation(libs.junit)
}
