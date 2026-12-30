pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Shevery native API (spec §5.3): exact-pinned 14.7.0 artifacts,
        // content-filtered to its own group, checksum-verified via
        // gradle/verification-metadata.xml.
        maven {
            url = uri("https://raw.githubusercontent.com/HmnDev-Tech/Shevery-API/maven")
            content { includeGroup("com.hamondev.shevery.api") }
        }
    }
}
rootProject.name = "ParcelHatch"
include(":app")
