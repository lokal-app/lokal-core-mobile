plugins { kotlin("multiplatform"); id("com.android.kotlin.multiplatform.library"); `maven-publish` }
kotlin {
    // Android host tests run the fixture's tests on the computer.
    android { namespace = "fixture.provider"; compileSdk = 36; minSdk = 24; withHostTest {} }
    iosSimulatorArm64()
    // kotlin("test") and core-test-kit come from the producer convention.
}
kotlin { sourceSets { commonMain.dependencies { api(project(":core")) } } }
// One block for both API files: api/provider.klib.api, which is Kotlin's, and api/android/provider.api, which is the
// producer plugin's. Neither lists onlyForThisSdksModules().
kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation { filters { exclude { annotatedWith.add("fixture.ProviderModuleApi") } } }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("expectedNickname", providers.gradleProperty("sdkNickname").orElse("calling").get())
    systemProperty("identifierDisabled", providers.gradleProperty("testDisableIdentifier").orElse("false").get())
}

if (providers.gradleProperty("testProviderEnabled").orNull == "true") {
    configure<com.lokalapps.sdk.core.producer.LokalLoggingExtension> { identifierEnabled.set(true) }
}
if (providers.gradleProperty("testRemoveRuntime").orNull == "true") {
    configurations.getByName("commonMainApi").dependencies.removeIf { it.group == "com.lokalapps.sdk.core" && it.name == "core-runtime" }
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("providerEnabled", providers.gradleProperty("testProviderEnabled").orElse("false").get())
}
