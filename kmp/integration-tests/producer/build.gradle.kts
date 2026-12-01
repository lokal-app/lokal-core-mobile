plugins {
    kotlin("multiplatform") version "2.4.10" apply false
    id("com.android.kotlin.multiplatform.library") version "9.2.1" apply false
    id("com.lokalapps.sdk.core.producer") version "0.0.1"
}
allprojects { group = "com.example.callingsdk"; version = "1.0.0" }
if (providers.gradleProperty("testDisableIdentifier").orNull == "true") {
    lokalLogging { identifierEnabled.set(false) }
}
