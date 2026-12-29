plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.library)
}

kotlin {
    jvm("desktop")
    iosArm64()
    iosSimulatorArm64()
    android {
        namespace = "app.momently.media"
        compileSdk {
            version = release(libs.versions.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.compileMinor.get().toInt()
            }
        }
        minSdk = libs.versions.minSdk.get().toInt()
        withHostTestBuilder {}
    }
    sourceSets {
        commonMain.dependencies {
            api(libs.coroutines.core)
            api(libs.datetime)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
