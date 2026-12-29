pluginManagement {
    repositories {
        mavenCentral()
        google {
            content {
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com[.]google.*")
            }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("com[.]google[.]android.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "Momently"
include(":media", ":data", ":shared", ":desktopApp", ":androidApp")
