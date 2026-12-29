plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Xiaomi Wearable SDK (xms-wearable-lib) is NOT redistributable: drop your copy into app/libs/
// to enable the direct-watch transport. Without it the app still builds and falls back to the
// clipboard export transport.
val xmsAar = file("libs/xms-wearable-lib_1.4_release.aar")

android {
    namespace = "dev.velaotp.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.velaotp.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    sourceSets {
        getByName("main") {
            if (xmsAar.exists()) java.srcDir("src/xms/java")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    if (xmsAar.exists()) implementation(files(xmsAar))

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
