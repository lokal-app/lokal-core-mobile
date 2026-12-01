plugins { kotlin("multiplatform"); id("com.android.kotlin.multiplatform.library"); `maven-publish` }
kotlin {
    // Android host tests run the fixture's tests on the computer.
    android { namespace = "fixture.core"; compileSdk = 36; minSdk = 24; withHostTest {} }
    iosSimulatorArm64()
}
// Exercises the opt-out: the fixture's tests live in :provider. -PtestNoOptOut=true must fail validateLokalProducer.
if (providers.gradleProperty("testNoOptOut").orNull != "true") {
    lokalSdk { allowNoTests("The fixture's tests live in :provider.") }
}
// -PtestUncheckedAbi=true must skip :core's ABI checks.
if (providers.gradleProperty("testUncheckedAbi").orNull == "true") {
    lokalSdk { uncheckedAbi("Fixture: exercising the opt-out.") }
}


if (providers.gradleProperty("testUnsupportedReference").orNull == "true") {
    kotlin { sourceSets { commonMain { kotlin.srcDir("src/unsupported") } } }
}
