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
    }
}

rootProject.name = "Ferngeist"
include(":app")
include(":core:model")
include(":core:common")
include(":data:database")
include(":acp-bridge")
include(":gateway-client")
include(":porthole-client")
include(":feature:serverlist")
include(":feature:sessionlist")
include(":feature:chat")
include(":core:git")
include(":e2e")
include(":konsist")

// The ACP SDK is built from our fork; this replaces the com.agentclientprotocol artifacts from Maven Central.
includeBuild("external/acp-kotlin-sdk")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
