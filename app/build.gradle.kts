plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.polariss.crdynbarpp"
    compileSdk = 37
    buildFeatures { compose = true }

    defaultConfig {
        applicationId = "com.polariss.crdynbarpp"
        minSdk = 34
        targetSdk = 36
        versionCode = 4
        versionName = "1.0.0"
    }

    androidResources {
        localeFilters += listOf("en", "zh-rCN", "zh-rTW", "ja", "ko")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.miuix.ui)
    implementation(libs.material.icons)
    implementation(libs.miuix.preference)
    implementation(libs.material.color.utilities)
    testImplementation(libs.junit)
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)
}
