pluginManagement {
    repositories {
        google()
        // Google-hosted Maven Central mirror avoids transient 429 responses from repo.maven.apache.org.
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Prefer the mirror for Central artifacts used by Android instrumentation (UTP).
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
    }
}
rootProject.name = "GuardianAdBlock"
include(":app")
