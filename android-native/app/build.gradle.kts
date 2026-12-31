plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.filelink.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.filelink.app"
        minSdk = 21
        targetSdk = 34
        versionCode = 175
        versionName = "5.8.6"
        vectorDrawables.useSupportLibrary = true
        // A version for Google Play may not sell plans in its own way: build it with -Pplay=1 (docs/PAYMENTS.md).
        buildConfigField("boolean", "PLAY", (project.findProperty("play") == "1").toString())
    }
    // Two separate apps: FileLink connects to your real PCs, FileLink Demo only shows pretend ones.
    flavorDimensions += "kind"
    productFlavors {
        create("real") {
            dimension = "kind"
            manifestPlaceholders["appName"] = "FileLink"
            buildConfigField("boolean", "DEMO", "false")
        }
        create("demo") {
            dimension = "kind"
            applicationIdSuffix = ".demo"
            manifestPlaceholders["appName"] = "FileLink Demo"
            buildConfigField("boolean", "DEMO", "true")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
