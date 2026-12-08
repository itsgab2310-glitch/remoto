pluginManagement {
    repositories {
        google()
        // Google's mirror of Maven Central (more reliable than repo.maven.apache.org from CI/containers).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google's mirror of Maven Central (more reliable than repo.maven.apache.org from CI/containers).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "Remoto"

include(":app")
include(":core:model")
include(":core:connection")
include(":core:data")
include(":discovery")
include(":protocol:androidtv")
include(":protocol:bravia")
include(":protocol:firetv")
include(":protocol:samsung")
include(":protocol:lg")
include(":protocol:roku")
include(":protocol:skyq")
