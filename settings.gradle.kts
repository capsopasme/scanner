pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "scanner"

include(
    ":app",
    ":core:model",
    ":core:data",
    ":core:vision",
    ":core:pdf",
    ":core:ui",
    ":feature:scan",
    ":feature:editor",
    ":feature:library",
    ":feature:reader",
)
