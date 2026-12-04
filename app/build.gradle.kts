plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.kiyoshift.wanderlog"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.kiyoshift.wanderlog"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // Signed with the same key as debug builds, so it installs over them on the phone
            // (keeping the recordings). A release build runs several times faster than a debug
            // one, which matters for the map's start-up on this phone.
            signingConfig = signingConfigs.getByName("debug")
            // Off: shrinking Kotlin's library broke OkHttp (used by the map) at start-up.
            optimization {
                enable = false
            }
        }
    }
    testOptions {
        unitTests.all { test ->
            // Passes -Psessions=<folder> to ExportFrames, which writes frames.csv on the PC.
            project.findProperty("sessions")?.let { test.systemProperty("wanderlog.sessions", it) }
            // Session files are large; the default test memory is too small for them.
            test.maxHeapSize = "2g"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.play.services.location)
    implementation(libs.maplibre.opengl)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}