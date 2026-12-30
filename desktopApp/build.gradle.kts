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
    testImplementation(kotlin("test"))
}

val releaseVersion = providers.environmentVariable("RELEASE_VERSION").getOrElse("0.1.0")
val releaseBuild = providers.environmentVariable("RELEASE_BUILD").orNull

compose.desktop {
    application {
        mainClass = "app.momently.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Momently"
            packageVersion = releaseVersion
            description = "Personal media journal"
            modules("java.sql", "java.prefs", "jdk.unsupported", "jdk.localedata")
            macOS {
                iconFile.set(project.file("icons/Momently.icns"))
                bundleID = "app.momently"
                // JDK 21 jpackage requires a positive first version component on macOS.
                packageVersion = if (releaseVersion.startsWith("0.")) "1.0.0" else releaseVersion
                if (releaseBuild != null) packageBuildVersion = releaseBuild
            }
            linux {
                iconFile.set(project.file("src/main/resources/app/momently/Momently.png"))
                packageName = "momently"
                if (releaseBuild != null) appRelease = releaseBuild
            }
            windows {
                iconFile.set(project.file("icons/Momently.ico"))
                menu = true
                upgradeUuid = "74d28b45-cd11-499d-949b-62426d7dff54"
            }
        }
    }
}
