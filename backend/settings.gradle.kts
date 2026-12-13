pluginManagement {
    repositories {
        maven("https://repo1.maven.org/maven2") // Maven Central
        gradlePluginPortal()
    }
}

rootProject.name = "fabula-backend"

include("api", "socket-service")
