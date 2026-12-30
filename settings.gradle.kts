pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // Only for libadb-android and its SPAKE2 library (:helper), which are published nowhere else.
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\.MuntashirAkon(\\..*)?") } }
    }
}
rootProject.name = "pocket-omp"
include(":app")
include(":helper")
