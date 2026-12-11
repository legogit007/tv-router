pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
// Lets Gradle download the JDK named in gradle/gradle-daemon-jvm.properties
// when it isn't installed (docs.gradle.org: "Toolchains for JVM projects",
// "Gradle Daemon" > "Daemon JVM criteria").
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "TVRouter"
include(":app")
include(":baselineprofile")
