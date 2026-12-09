import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `java-gradle-plugin`
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        // Core's own plugins use what the marker keeps from SDKs.
        optIn.add("com.lokalapps.sdk.core.buildtools.CoreHostApi")
        jvmTarget.set(JvmTarget.JVM_11)
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    implementation(libs.kotlin.stdlib)
    api(project(":gradle-plugins:host-spi"))
    implementation(project(":gradle-plugins:usage-check"))
    compileOnly(libs.kotlin.gradle.plugin)
    testImplementation(libs.kotlin.gradle.plugin)
    testImplementation(kotlin("test-junit"))
    testImplementation(gradleApi())
    testImplementation(gradleTestKit())
}

tasks.test { jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED") }

gradlePlugin {
    plugins.create("lokalSdkHostPlugin") {
        id = "com.lokalapps.sdk.core.host"
        implementationClass = "com.lokalapps.sdk.core.buildtools.LokalSdkHostPlugin"
    }
}

val generateRuntimeManifest by tasks.registering {
    val artifacts = rootProject.project(":runtime").subprojects.map { it.name }.sorted()
    val output = layout.buildDirectory.dir("generated/runtimeManifest")
    val version = project.version.toString()
    inputs.property("runtimeArtifacts", artifacts)
    inputs.property("version", version)
    outputs.dir(output)
    doLast {
        output.get().file("lokal-core-runtime-artifacts.properties").asFile.apply {
            parentFile.mkdirs()
            writeText("artifacts=${artifacts.joinToString(",")}\nversion=$version\n")
        }
    }
}
sourceSets.main { resources.srcDir(generateRuntimeManifest) }
