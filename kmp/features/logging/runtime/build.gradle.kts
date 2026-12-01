import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
    // The public API is kept in api/ and checked by `check`. After a deliberate change, run updateKotlinAbi and review the diff.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {}
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
    }
    android {
        namespace = "com.lokalapps.sdk.core.logging"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        withHostTest {}
    }
    // oslog: a C wrapper that gives os_log the constant format it needs (PlatformLog.ios.kt).
    listOf(iosX64(), iosArm64(), iosSimulatorArm64()).forEach { it.compilations.getByName("main").cinterops.create("oslog") }

    sourceSets {
        commonMain.dependencies { implementation(libs.kotlin.stdlib) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
