plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("DEVLEN_KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("DEVLEN_KEYSTORE_PASSWORD").orNull
val versionCodeValue = providers.gradleProperty("versionCode").orElse("1").get().toInt()

android {
    packaging { resources { excludes += "META-INF/versions/**/OSGI-INF/MANIFEST.MF" } }
    namespace = "dev.devlen"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.devlen"
        minSdk = 26
        // Sideload prototype: Android blocks this execution model for target SDK 29+.
        targetSdk = 28
        versionCode = versionCodeValue
        versionName = "1.0"
    }

    signingConfigs {
        if (releaseKeystorePath != null && releaseKeystorePassword != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseKeystorePassword
                keyAlias = "devlen"
                keyPassword = releaseKeystorePassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (releaseKeystorePath != null && releaseKeystorePassword != null) {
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
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.runtime:runtime-livedata")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("com.github.mwiede:jsch:0.2.21")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r")
    implementation("com.github.termux.termux-app:terminal-emulator:v0.118.0")
    implementation("com.github.termux.termux-app:terminal-view:v0.118.0")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}
