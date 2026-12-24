import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Read local.properties for secrets
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) load(file.inputStream())
}

val gitCommit: String = runCatching {
    val hash = providers.exec { commandLine("git", "rev-parse", "--short", "HEAD") }.standardOutput.asText.get().trim()
    val dirty = providers.exec { commandLine("git", "status", "--porcelain", "--", projectDir.path) }.standardOutput.asText.get().isNotBlank()
    if (dirty) "$hash+" else hash
}.getOrDefault("unknown")

android {
    namespace = "com.example.linxlogger"
    compileSdk = 35

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "com.example.linxlogger"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        // Inject MAC address into BuildConfig — never hardcoded in source
        buildConfigField(
            "String",
            "LINX_DEVICE_MAC",
            "\"${localProperties.getProperty("LINX_DEVICE_MAC", "AA:BB:CC:DD:EE:FF")}\""
        )
        // Which code a build was made from, shown at the bottom of Settings (2026-12-24): the short commit, "+" when
        // app/ had uncommitted changes. Changes only with the commit, so builds stay cacheable.
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
    }

    // M19: "real" = the app with the Linx sensor (unchanged); "mock" = a simulated CGM with test
    // scenarios, installs next to it (own app id, database and settings), no Bluetooth needed.
    flavorDimensions += "source"
    productFlavors {
        create("real") {
            dimension = "source"
        }
        create("mock") {
            dimension = "source"
            applicationIdSuffix = ".mock"
            versionNameSuffix = "-mock"
            // The mock never uses a real sensor address.
            buildConfigField("String", "LINX_DEVICE_MAC", "\"AA:BB:CC:DD:EE:FF\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }
}

// Exported schemas are test assets for MigrationTestHelper.
android.sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")

ksp {
    // Exported Room schemas (committed) — needed to write and test migrations (M9 adds a table).
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Upload HTTP client (the InfluxDB uploader, M12a). Nightscout + Retrofit removed 2026-12-07.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // M20a: Wearable Data Layer — pushes the glucose text to the watch app (wear/)
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    // play-services-base pulls androidx.fragment 1.0 (lint InvalidFragmentVersionForActivityResult) — pin a current one
    implementation("androidx.fragment:fragment:1.8.5")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
}