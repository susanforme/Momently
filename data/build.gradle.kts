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
            implementation(libs.ktor.core)
            implementation("dev.whyoleg.cryptography:cryptography-core:0.6.0")
            implementation("com.squareup.okio:okio:3.17.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.ktor.mock)
        }
        androidMain.dependencies {
            implementation(libs.sql.android)
            implementation("dev.whyoleg.cryptography:cryptography-provider-jdk:0.6.0")
            implementation(libs.ktor.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.sql.native)
            implementation(libs.ktor.darwin)
            implementation("dev.whyoleg.cryptography:cryptography-provider-cryptokit:0.6.0")
            implementation("dev.whyoleg.cryptography:cryptography-provider-apple:0.6.0")
        }
        named("desktopMain") {
            dependencies {
                implementation(libs.sql.desktop)
                implementation("dev.whyoleg.cryptography:cryptography-provider-jdk:0.6.0")
                implementation(libs.ktor.okhttp)
                implementation("net.java.dev.jna:jna:5.19.1")
            }
        }
    }
}

sqldelight {
    databases {
        create("MomentlyDatabase") {
            packageName.set("app.momently.db")
        }
    }
}
