pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven(url = "https://cache-redirector.jetbrains.com/repo1.maven.org/maven2")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven(url = "https://cache-redirector.jetbrains.com/repo1.maven.org/maven2")
        mavenCentral()
        maven(url = "https://jitpack.io")
    }
}

rootProject.name = "QuickDocuments"

include(":app")
include(":core:model")
include(":core:database")
include(":core:document-engine")
include(":core:scanner")
