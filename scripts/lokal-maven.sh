# Where Lokal's libraries are published. The release scripts source this.
#
# MAVEN_REPOSITORY is the address builds read. MAVEN_REPOSITORY_SOURCE is the GitHub repository behind it, whose
# "Add a release" workflow takes a release from a library and checks it before it's published.
MAVEN_REPOSITORY='https://lokal-app.github.io/maven'
MAVEN_REPOSITORY_SOURCE='lokal-app/maven'

# The address of Core's POM at a version: there once the version is published.
core_pom_url() { echo "$MAVEN_REPOSITORY/com/lokalapps/sdk/core/core-runtime/$1/core-runtime-$1.pom"; }
