plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseSigning = listOf(
    "QINLY_KEYSTORE", "QINLY_STORE_PASSWORD", "QINLY_KEY_ALIAS", "QINLY_KEY_PASSWORD",
).associateWith { providers.environmentVariable(it).orNull?.takeUnless(String::isBlank) }
val releaseSigningConfigured = releaseSigning.values.all { !it.isNullOrBlank() }
check(releaseSigningConfigured || releaseSigning.values.all { it == null }) {
    "Set all four QINLY release signing environment variables, or leave all unset."
}

android {
    namespace = "com.qinly.music"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.qinly.music"
        minSdk = 24
        targetSdk = 36
        versionCode = 13
        versionName = "0.7.0.3"
    }

    buildFeatures { compose = true }

    if (releaseSigningConfigured) {
        signingConfigs.create("release") {
            storeFile = file(releaseSigning.getValue("QINLY_KEYSTORE")!!)
            storePassword = releaseSigning.getValue("QINLY_STORE_PASSWORD")
            keyAlias = releaseSigning.getValue("QINLY_KEY_ALIAS")
            keyPassword = releaseSigning.getValue("QINLY_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.media3:media3-exoplayer:1.10.2")
    implementation("androidx.media3:media3-common:1.10.2")
    implementation("androidx.media3:media3-session:1.10.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
