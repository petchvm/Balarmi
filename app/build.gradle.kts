plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.balarmi"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.balarmi"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "3.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Notes for library authors that an app has no use for.
        resources.excludes += setOf("META-INF/**", "kotlin/**", "**.kotlin_builtins", "*.json")
    }
}

dependencies {
    testImplementation(libs.junit)
}
