plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.library)
    alias(libs.plugins.serialization)
    alias(libs.plugins.sqldelight)
}

kotlin {
    jvm("desktop")
    iosArm64()
    iosSimulatorArm64()
    android {
        namespace = "app.momently.data"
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
            api(project(":media"))
            implementation(libs.sql.coroutines)
            implementation(libs.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
        androidMain.dependencies { implementation(libs.sql.android) }
        iosMain.dependencies { implementation(libs.sql.native) }
        named("desktopMain") { dependencies { implementation(libs.sql.desktop) } }
    }
}

sqldelight {
    databases {
        create("MomentlyDatabase") {
            packageName.set("app.momently.db")
        }
    }
}
