// M20a (minimal): the watch side — a complication data source showing the glucose text the phone pushes.
// Same application id as the phone app (required for the Wearable Data Layer), same real/mock flavours.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.linxlogger.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.linxlogger"
        minSdk = 30  // Wear OS 3 (Galaxy Watch 4)
        targetSdk = 34
        versionCode = 2
        versionName = "1.0"
    }

    flavorDimensions += "source"
    productFlavors {
        create("real") { dimension = "source" }
        // Pairs with the phone's mock build (com.example.linxlogger.mock).
        create("mock") {
            dimension = "source"
            applicationIdSuffix = ".mock"
            versionNameSuffix = "-mock"
        }
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
}

dependencies {
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
