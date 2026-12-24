import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signaturdaten liegen ausserhalb des Repositorys (tools/schluessel_anlegen.sh)
val keystoreFile = rootProject.file("keystore.properties")
// Nur fuer Testlaeufe ueberschreibbar; der normale Build nutzt GitHub und HTTPS.
val updateBaseUrl = (project.findProperty("gnosUpdateBase") as String?)
    ?: "https://github.com/DL4QB/gnos-mobile/releases"
val allowCleartext = (project.findProperty("gnosCleartext") as String?) == "true"

android {
    namespace = "de.gnos.mobile"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "29.0.14206865"
    defaultConfig {
        applicationId = "de.gnos.mobile"
        minSdk = 26
        targetSdk = 37
        versionCode = 64
        versionName = "1.3.33"
        manifestPlaceholders["usesCleartextTraffic"] = allowCleartext.toString()
        buildConfigField(
            "String",
            "UPDATE_BASE_URL",
            "\"${updateBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    signingConfigs {
        if (keystoreFile.isFile) {
            create("release") {
                val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }
    // Zwei Vertriebswege mit gleichem Paketnamen: github (Selbst-Update per APK)
    // und play (Google Play, dort ohne eingeschraenkte Berechtigungen und ohne In-App-Installer).
    flavorDimensions += "vertrieb"
    productFlavors {
        create("github") {
            dimension = "vertrieb"
            buildConfigField("boolean", "PLAY_BUILD", "false")
        }
        create("play") {
            dimension = "vertrieb"
            buildConfigField("boolean", "PLAY_BUILD", "true")
        }
    }
    buildTypes {
        release {
            // Ohne Schluessel entsteht eine unsignierte APK; Minify bewusst aus
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    externalNativeBuild {
        cmake {
            path = file("../native/CMakeLists.txt")
            version = "3.31.6"
        }
    }
    sourceSets.getByName("main").kotlin.directories.add("../native/kotlin")
    sourceSets.getByName("main").kotlin.directories.add("../protocol/src/main/kotlin")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("com.github.mik3y:usb-serial-for-android:v3.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
