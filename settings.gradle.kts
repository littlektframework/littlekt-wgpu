pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement { repositories { mavenCentral() } }

rootProject.name = "littlekt-wgpu"

include(":bindings")

project(":bindings").name = "wgpu"
