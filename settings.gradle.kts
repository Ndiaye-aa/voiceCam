pluginManagement {
    repositories {
        google()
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

rootProject.name = "VoiceCam"

include(
    ":core:domain",
    ":core:app",
    ":audio",
    ":camera:samsung",
    ":system:shizuku",
    ":service",
    ":app",
)
