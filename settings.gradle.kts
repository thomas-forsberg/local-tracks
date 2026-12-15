rootProject.name = "local-tracks"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

include(":shared")

// Builds the trail files the app downloads (tools/trailpack/build-trails.sh).
include(":trailpack")
project(":trailpack").projectDir = file("tools/trailpack")
