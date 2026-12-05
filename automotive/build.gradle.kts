import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// Datadog RUM for CarJamming: datadog.properties (gitignored). Empty values disable telemetry.
val datadogProps = Properties().apply {
    rootProject.file("datadog.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// Release signing for CarJamming: keystore.properties (gitignored, see RELEASING.md).
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

plugins {
    id("com.android.application")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "be.bendardenne.jellyfin.aaos"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.jobmachine.carjamming"
        minSdk = 29
        targetSdk = 36
        // Bump for every Play upload; the version name shows it (e.g. 1.0.7) so the installed
        // build is visible in Settings.
        versionCode = 12
        versionName = "1.0.$versionCode"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Used as the account type in res/xml/authenticator.xml (see Authenticator.ACCOUNT_TYPE).
        resValue("string", "account_type", applicationId!!)

    }

    // public: what goes on the Play Store, no telemetry (not even the SDK).
    // telemetry: Datadog RUM for my own testing builds, under its own package so the public app's
    // data-safety declaration stays "no data collected".
    flavorDimensions += "distribution"
    productFlavors {
        create("public") {
            dimension = "distribution"
        }
        create("telemetry") {
            dimension = "distribution"
            applicationIdSuffix = ".testing"
            // Shows in the Play Console release name and Settings → App version (e.g. 1.0.9-telemetry).
            versionNameSuffix = "-telemetry"
            resValue("string", "account_type", "org.jobmachine.carjamming.testing")
            for ((field, key) in listOf(
                "DD_CLIENT_TOKEN" to "clientToken", "DD_APPLICATION_ID" to "applicationId",
                "DD_REMOTE_CONFIG_ID" to "remoteConfigurationId", "DD_SITE" to "site",
            )) {
                buildConfigField("String", field, "\"${datadogProps.getProperty(key, "")}\"")
            }
        }
    }

    buildFeatures {
        buildConfig = true
        dataBinding = true
        resValues = true
        viewBinding = true
    }

    signingConfigs {
        if (!keystoreProps.isEmpty) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.car:car:1.0.0-alpha7")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.3.0")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.databinding:databinding-runtime:9.1.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.media3:media3-exoplayer:1.9.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.2")
    implementation("androidx.media3:media3-session:1.9.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.9.2")
    "telemetryImplementation"("com.datadoghq:dd-sdk-android-rum:3.16.0")
    "telemetryImplementation"("com.datadoghq:dd-sdk-android-okhttp:3.16.0")
    implementation("androidx.media3:media3-ui:1.9.2")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("org.jellyfin.sdk:jellyfin-core:1.8.6")
    implementation("com.google.dagger:hilt-android:2.59.2")
    implementation("org.slf4j:slf4j-api:2.0.17")
    implementation("org.slf4j:slf4j-android:1.7.36")
    ksp("com.google.dagger:hilt-compiler:2.59.2")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}