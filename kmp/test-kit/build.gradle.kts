import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
    }
    android {
        namespace = "com.lokalapps.sdk.core.testkit"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        withHostTest {}
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.stdlib)
            api(project(":runtime:core-logging"))
            // runSdkTest keeps SdkSecrets and SdkFiles in memory: a test has no keystore, and should leave no files.
            implementation(project(":runtime:core-settings"))
            api(kotlin("test"))
            api(libs.coroutines.test)
            api(libs.serialization.json)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
