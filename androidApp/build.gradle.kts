plugins {
    alias(libs.plugins.application)
    alias(libs.plugins.compiler)
}

android {
    namespace = "app.momently"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "app.momently"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.compileSdk.get().toInt()
        versionCode = providers.environmentVariable("RELEASE_BUILD").orNull?.toInt() ?: 1
        versionName = providers.environmentVariable("RELEASE_VERSION").getOrElse("0.1.0")
        testInstrumentationRunner = "app.momently.ServerPlatformProbe"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":data"))
    implementation(libs.activity)
    implementation("androidx.work:work-runtime:2.12.0")
    implementation(libs.foundation)
    implementation(libs.material3)
}
