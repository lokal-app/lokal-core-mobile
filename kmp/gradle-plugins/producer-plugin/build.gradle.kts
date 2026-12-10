import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-gradle-plugin`
    `maven-publish`
}
kotlin {
    jvmToolchain(17)
    // What an SDK's build script sets, `lokalSdk { }` and `lokalLogging { }`, is kept in api/ and checked by `check`.
    // The rest of this module is the plugin's own and may change.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {
        filters { include { byNames.add("com.lokalapps.sdk.core.producer.Lokal*Extension") } }
    }
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11); languageVersion.set(KotlinVersion.KOTLIN_2_1); apiVersion.set(KotlinVersion.KOTLIN_2_1) }
}
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
dependencies {
    implementation(libs.kotlin.stdlib)
    compileOnly(libs.kotlin.gradle.plugin)
    testImplementation(libs.kotlin.gradle.plugin)
    testImplementation(kotlin("test-junit"))
}
val generateVersions by tasks.registering {
    val output = layout.buildDirectory.dir("generated/versions")
    inputs.property("coreVersion", project.version.toString())
    inputs.property("kotlinVersion", libs.versions.kotlin.get())
    outputs.dir(output)
    val coreVersion = project.version.toString()
    val kotlinVersion = libs.versions.kotlin.get()
    doLast {
        output.get().file("lokal-core-producer.properties").asFile.apply {
            parentFile.mkdirs()
            writeText("coreVersion=$coreVersion\nkotlinVersion=$kotlinVersion\n")
        }
    }
}
sourceSets.main { resources.srcDir(generateVersions) }
// Kotlin's abi-tools, which the plugin runs in a classloader of its own: AndroidAbiFiltersTest hands it to the task
// as a module's build does.
val abiToolsForTests: Configuration by configurations.creating { isCanBeConsumed = false }
dependencies { abiToolsForTests(libs.kotlin.abi.tools) }
tasks.test {
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    val abiTools: FileCollection = abiToolsForTests
    inputs.files(abiTools).withPropertyName("abiTools").withNormalizer(ClasspathNormalizer::class)
    doFirst { systemProperty("abiToolsClasspath", abiTools.asPath) }
}
gradlePlugin {
    plugins.create("producer") {
        id = "com.lokalapps.sdk.core.producer"
        implementationClass = "com.lokalapps.sdk.core.producer.LokalProducerPlugin"
    }
    plugins.create("logging") {
        id = "com.lokalapps.sdk.core.logging"
        implementationClass = "com.lokalapps.sdk.core.producer.LokalLoggingPlugin"
    }
}
