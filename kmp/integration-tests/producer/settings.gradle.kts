// Core comes from Maven Local here: this build tests the artifacts just published from the tree. Nothing else does.
pluginManagement { repositories { mavenLocal { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }; google(); gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenLocal { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }; google(); mavenCentral() } }
rootProject.name = "producer-integration"
include(":core", ":provider")
