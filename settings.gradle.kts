pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://nexus.gtnewhorizons.com/repository/public/") }
            filter { includeGroupAndSubgroups("com.gtnewhorizons") }
        }
    }
    plugins {
        id("com.gtnewhorizons.retrofuturagradle") version "2.0.4"
        id("com.gradleup.shadow") version "9.6.1"
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "superchunk-1122"
