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

rootProject.name = "rt950pro-android"
include(
    ":app",
    ":core-protocol",
    ":core-transport-api",
    ":core-transport-ble",
    ":core-transport-mock",
    ":core-session",
    ":core-radio-repo",
    ":core-aprs",
    ":core-sat",
    ":core-sstv",
)
