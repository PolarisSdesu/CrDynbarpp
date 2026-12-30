import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val signingFile = gradle.gradleUserHomeDir.resolve("crdynbarpp/signing.properties")
val releaseCredentials = providers.fileContents(layout.file(providers.provider { signingFile })).asText.orNull
    ?.let { text -> Properties().apply { load(text.reader()) } }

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

    signingConfigs {
        if (releaseCredentials != null) {
            create("release") {
                storeFile = file(releaseCredentials.getValue("storeFile"))
                storePassword = releaseCredentials.getValue("storePassword") as String
                keyAlias = "key0"
                keyPassword = releaseCredentials.getValue("keyPassword") as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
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
