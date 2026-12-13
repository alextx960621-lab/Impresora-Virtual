pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal(); maven("https://maven-central.storage-download.googleapis.com/maven2/") } }
dependencyResolutionManagement { repositories { google(); mavenCentral(); maven("https://maven-central.storage-download.googleapis.com/maven2/") } }
rootProject.name = "ImpresoraVirtual"
include(":app")
