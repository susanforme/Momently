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
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "app.momently.ServerPlatformProbe"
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
