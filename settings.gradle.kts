pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../mochi-compose/gradle/libs.versions.toml")) }
    }
}
rootProject.name = "Beacon"
include(":app", ":mochi", ":icons")
