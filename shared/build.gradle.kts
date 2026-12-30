plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compiler)
}

kotlin {
    jvm("desktop")
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }
    android {
        namespace = "app.momently.shared"
        compileSdk {
            version = release(libs.versions.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.compileMinor.get().toInt()
            }
        }
        minSdk = libs.versions.minSdk.get().toInt()
        androidResources { enable = true }
        withHostTestBuilder {}
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":media"))
            implementation(project(":data"))
            implementation(libs.material3)
            implementation("io.github.alexzhirkevich:qrose-encoder-matrix:1.3.1")
            implementation("com.squareup.okio:okio:3.17.0")
            implementation(libs.foundation)
            implementation(libs.navigationevent)
            implementation(libs.resources)
        }
        named("desktopMain") {
            dependencies {
                // The desktop credential vault already ships this exact JNA runtime.
                implementation("net.java.dev.jna:jna:5.19.1")
            }
        }
        named("desktopTest") {
            dependencies {
                implementation(libs.compose.test)
                implementation(libs.coroutines.swing)
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}

compose.resources {
    packageOfResClass = "app.momently.resources"
}
