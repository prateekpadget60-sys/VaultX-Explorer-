import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Optional. Lets test builds from different machines share one signing key, so
// each new test APK installs over the last one. See README.md.
val testSigning = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "com.vaultx.explorer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.vaultx.explorer"
        minSdk = 30
        targetSdk = 36
        versionCode = 9
        versionName = "0.5.1"

        // Set in gradle.properties once the app is registered with Google and Microsoft. See README.md.
        buildConfigField("boolean", "GOOGLE_DRIVE", providers.gradleProperty("vaultx.googleDrive").getOrElse("false"))
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", "\"${providers.gradleProperty("vaultx.oneDriveClientId").getOrElse("")}\"")
    }

    signingConfigs {
        if (testSigning.isNotEmpty()) {
            getByName("debug") {
                storeFile = file(testSigning.getProperty("storeFile"))
                storePassword = testSigning.getProperty("storePassword")
                keyAlias = testSigning.getProperty("keyAlias")
                keyPassword = testSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The APK handed to testers: optimised like a release, signed with the test key.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Tables for signatures that the shared folder library never uses.
    packaging { resources.excludes += "org/bouncycastle/pqc/**" }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Android file names are always UTF-8. Make the test JVM match on any machine.
            all { it.environment("LC_ALL", "C.UTF-8") }
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.navigation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.core)
    implementation(libs.zip4j)
    implementation(libs.serialization.json)
    implementation(libs.commons.net)
    implementation(libs.smbj)
    implementation(libs.dcerpc)
    implementation(libs.okhttp)
    implementation(libs.play.auth)

    debugImplementation(libs.compose.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.ftpserver)
    testImplementation(libs.conscrypt)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.compose.test)
}
