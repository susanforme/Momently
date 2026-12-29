import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.compiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":data"))
    implementation(libs.foundation)
    implementation(libs.coroutines.swing)
}

compose.desktop {
    application {
        mainClass = "app.momently.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Momently"
            packageVersion = "0.1.0"
            description = "Personal media journal"
            modules("java.sql", "java.prefs", "jdk.unsupported", "jdk.localedata")
            macOS {
                bundleID = "app.momently"
                // JDK 21 jpackage requires a positive first version component on macOS.
                packageVersion = "1.0.0"
            }
            linux { packageName = "momently" }
            windows {
                menu = true
                upgradeUuid = "74d28b45-cd11-499d-949b-62426d7dff54"
            }
        }
    }
}
