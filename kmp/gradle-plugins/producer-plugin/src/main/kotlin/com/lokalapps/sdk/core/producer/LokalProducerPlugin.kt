package com.lokalapps.sdk.core.producer

import org.gradle.api.*
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.*
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.work.DisableCachingByDefault
import java.io.File
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.*
import java.util.Properties

internal object CoreBuildVersions {
    private val values = Properties().apply {
        CoreBuildVersions::class.java.getResourceAsStream("/lokal-core-producer.properties")
            .let { checkNotNull(it) { "The producer plugin's lokal-core-producer.properties is missing from its jar" } }
            .use { load(it) }
    }
    val core: String = values.getProperty("coreVersion")
    val kotlin: String = values.getProperty("kotlinVersion")
}

/** A module's `lokalSdk { }` block in its build script. SDKs' build scripts write it, so it stays. */
internal const val SDK_BLOCK = "lokalSdk"

/** The Gradle property an SDK sets, in its gradle.properties, to choose its nickname. SDKs write it, so it stays. */
internal const val NICKNAME_PROPERTY = "sdkNickname"

/** Applied once to the SDK root; every KMP runtime module, including future ones, inherits it. */
class LokalProducerPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        require(target == target.rootProject) { "Apply com.lokalapps.sdk.core.producer to the SDK root project." }
        target.extensions.create("lokalLogging", LokalLoggingExtension::class.java).identifierEnabled.convention(true)
        target.allprojects { module ->
            module.plugins.withId("org.jetbrains.kotlin.multiplatform") {
                module.pluginManager.apply("com.lokalapps.sdk.core.logging")
            }
        }
        val violations = target.providers.provider {
            target.allprojects.filter { it.plugins.hasPlugin("org.jetbrains.kotlin.multiplatform") }.flatMap { module ->
                buildList {
                    if (!module.plugins.hasPlugin("com.lokalapps.sdk.core.logging")) {
                        add("Missing Core producer integration in ${module.path}")
                    }
                    if (module.configurations.getByName("commonMainApi").dependencies.none {
                        it.group == "com.lokalapps.sdk.core" && it.name == "core-runtime" && it.version == CoreBuildVersions.core
                    }) {
                        add("${module.path} must expose Core runtime ${CoreBuildVersions.core}; do not remove the automatic API dependency.")
                    }
                    val sdk = module.extensions.findByType(LokalSdkExtension::class.java)
                    if (sdk?.noTestsReason == null && !hasExecutingTests(module.projectDir.resolve("src"))) {
                        add("${module.path} has no test: no @Test under src/*Test/kotlin, so a green build proves nothing for it. " +
                            "Add one, or declare lokalSdk { allowNoTests(\"why\") } in its build script.")
                    }
                }
            }
        }
        val validate = target.tasks.register("validateLokalProducer", ValidateLokalProducer::class.java) { task ->
            task.group = "verification"
            task.description = "Checks all SDK runtime modules have Core runtime dependencies and logging instrumentation."
            task.violations.set(violations)
        }
        target.allprojects { module ->
            module.tasks.matching { it.name == "check" || it.name.startsWith("publish") }.configureEach { it.dependsOn(validate) }
        }
    }
}

@DisableCachingByDefault(because = "Checks the build's configuration; there is no output to cache")
abstract class ValidateLokalProducer : DefaultTask() {
    @get:Input abstract val violations: ListProperty<String>

    @TaskAction fun validate() {
        val messages = violations.get()
        check(messages.isEmpty()) { messages.joinToString("\n") }
    }
}

abstract class LokalLoggingExtension {
    abstract val identifierEnabled: Property<Boolean>
}

/**
 * Per-module producer settings, `lokalSdk { … }` in a KMP module's build script. Both choices need a reason, so the
 * build script records why the module is an exception.
 */
abstract class LokalSdkExtension {
    internal var noTestsReason: String? = null
    internal var skipIosTestBinariesReason: String? = null

    /** This module has no tests on purpose: `validateLokalProducer` won't ask it for one. */
    fun allowNoTests(reason: String) {
        require(reason.isNotBlank()) { "allowNoTests needs a reason." }
        noTestsReason = reason
    }

    internal var uncheckedAbiReason: String? = null

    /**
     * This module's public ABI isn't recorded in `api/` or checked. Every runtime module is a published binary that
     * SDKs and apps compile against, so this is for a module nothing outside the SDK links to.
     */
    fun uncheckedAbi(reason: String) {
        require(reason.isNotBlank()) { "uncheckedAbi needs a reason." }
        uncheckedAbiReason = reason
    }

    /**
     * Doesn't build or run this module's iOS test binaries; its tests run on Android's host tests only. For a module
     * whose vendor framework can be bound (cinterop needs only its headers) but not linked into a test executable.
     */
    fun skipIosTestBinaries(reason: String) {
        require(reason.isNotBlank()) { "skipIosTestBinaries needs a reason." }
        skipIosTestBinariesReason = reason
    }
}

/** The link and run tasks of a module's iOS tests. Leaving a link task enabled would still fail the build. */
private val IOS_TEST_TASKS = listOf(
    "linkDebugTestIosArm64", "linkDebugTestIosSimulatorArm64", "iosSimulatorArm64Test",
)

/** Whether a test source set under [src] (`src/<name>Test/kotlin`) has a `@Test`. A text check: it needn't compile anything. */
internal fun hasExecutingTests(src: File): Boolean {
    val annotation = Regex("""@Test\b""")
    return (src.listFiles() ?: emptyArray())
        .filter { it.isDirectory && it.name.endsWith("Test") }
        .flatMap { it.resolve("kotlin").walkTopDown().filter { file -> file.isFile && file.extension == "kt" } }
        .any { annotation.containsMatchIn(it.readText()) }
}

internal data class ResolvedSdkIdentity(val id: String, val nickname: String, val metadataPackage: String)

internal fun resolveSdkIdentity(group: String, customNickname: String?, modulePath: String): ResolvedSdkIdentity {
    require(group.isNotBlank() && group != "unspecified" && group.split('.').all { it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) }) {
        "Set a valid Maven group for $modulePath so Core can identify its SDK."
    }
    val nickname = customNickname ?: group.substringAfterLast('.').replace(Regex("sdk$", RegexOption.IGNORE_CASE), "")
    require(nickname.isNotBlank() && nickname == nickname.trim() && nickname.length <= 64 && nickname.none { it.isISOControl() || it == '[' || it == ']' }) {
        "sdkNickname must contain 1–64 printable characters without brackets or surrounding whitespace. Use lokalLogging.identifierEnabled=false to disable prefixes."
    }
    val suffix = modulePath.split(':').filter { it.isNotBlank() }.joinToString(".") {
        "m_" + it.map { character ->
            if (character.isLetterOrDigit() && character.code < 128) character.toString() else "_${character.code.toString(16)}"
        }.joinToString("")
    }.ifEmpty { "m_root" }
    return ResolvedSdkIdentity(group, nickname, "$group.metadata.$suffix")
}

@CacheableTask
abstract class GenerateSdkInfo : DefaultTask() {
    @get:Input abstract val sdkId: Property<String>
    @get:Input abstract val nickname: Property<String>
    @get:Input abstract val modulePath: Property<String>
    @get:Input abstract val version: Property<String>
    @get:Input abstract val packageName: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction fun generate() {
        val root = outputDirectory.get().asFile
        root.deleteRecursively()
        val output = root.resolve(packageName.get().replace('.', '/') + "/SdkInfo.kt")
        output.parentFile.mkdirs()
        val sdkName = sdkId.get().substringAfterLast('.').replace(Regex("sdk$", RegexOption.IGNORE_CASE), "")
        val parts = (listOf(sdkName) + modulePath.get().split(':').filter { it.isNotBlank() })
        val objectName = parts.joinToString("") { part ->
            part.split(Regex("[^A-Za-z0-9]+")).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
        } + "SdkInfo"
        output.writeText("""
            |package ${packageName.get()}
            |
            |import com.lokalapps.sdk.core.identity.SdkIdentity
            |
            |/** Generated SDK metadata; independent of the logging prefix setting. */
            |public object $objectName {
            |    public val identity: SdkIdentity = SdkIdentity(${literal(sdkId.get())}, ${literal(nickname.get())})
            |    public val id: String get() = identity.id
            |    public val nickname: String get() = identity.nickname
            |    public val module: String = ${literal(modulePath.get())}
            |    /** The SDK's published version: the build's project version, so it can't drift from the artifact. */
            |    public val version: String = ${literal(version.get())}
            |}
            |
            |/** Kotlin shorthand; the exported object has a stable SDK/module-specific Swift name. */
            |public typealias SdkInfo = $objectName
            |
        """.trimMargin())
    }
}

internal fun literal(value: String): String = "\"" + value.flatMap {
    when (it) { '\\' -> "\\\\"; '"' -> "\\\""; '$' -> "\\$"; '\n' -> "\\n"; '\r' -> "\\r"; else -> it.toString() }.toList()
}.joinToString("") + "\""

class LokalLoggingPlugin : KotlinCompilerPluginSupportPlugin {
    override fun apply(target: Project) {
        val kotlinVersion = target.getKotlinPluginVersion()
        check(kotlinVersion == CoreBuildVersions.kotlin) {
            "Core producer ${CoreBuildVersions.core} supports Kotlin ${CoreBuildVersions.kotlin}; found $kotlinVersion. Use a matching producer release."
        }
        val extension = target.extensions.findByType(LokalLoggingExtension::class.java)
            ?: target.extensions.create("lokalLogging", LokalLoggingExtension::class.java)
        val rootExtension = target.rootProject.extensions.findByType(LokalLoggingExtension::class.java)
        if (target != target.rootProject || rootExtension == null) {
            extension.identifierEnabled.convention(rootExtension?.identifierEnabled ?: target.providers.provider { true })
        }
        val group = target.providers.provider { target.group.toString() }
        val customNickname = target.providers.gradleProperty(NICKNAME_PROPERTY)
        val identity = group.map { resolveSdkIdentity(it, customNickname.orNull, target.path) }
        val sdk = target.extensions.create(SDK_BLOCK, LokalSdkExtension::class.java)
        target.registerAndroidAbiTasks(kotlinVersion)
        val generate = target.tasks.register("generateLokalSdkInfo", GenerateSdkInfo::class.java) {
            it.sdkId.set(identity.map { identity -> identity.id })
            it.nickname.set(identity.map { identity -> identity.nickname })
            it.packageName.set(identity.map { identity -> identity.metadataPackage })
            it.modulePath.set(target.path)
            it.version.set(target.providers.provider { target.version.toString() })
            it.outputDirectory.set(target.layout.buildDirectory.dir("generated/lokalSdkInfo/commonMain"))
        }
        target.plugins.withId("org.jetbrains.kotlin.multiplatform") {
            val kotlin = target.extensions.getByType(KotlinMultiplatformExtension::class.java)
            kotlin.sourceSets.getByName("commonMain").apply {
                dependencies { api("com.lokalapps.sdk.core:core-runtime:${CoreBuildVersions.core}") }
                this.kotlin.srcDir(generate.flatMap { it.outputDirectory })
            }
            // Every module can host a test without declaring the plumbing: kotlin-test at the SDK's Kotlin, and Core's
            // test kit, which brings kotlinx-coroutines-test and RecordingLogger.
            kotlin.sourceSets.getByName("commonTest").dependencies {
                implementation(kotlin("test"))
                implementation("com.lokalapps.sdk.core:core-test-kit:${CoreBuildVersions.core}")
            }
            // A failed test prints its assertion message on the console, not only in the HTML report.
            target.tasks.withType(AbstractTestTask::class.java).configureEach { test ->
                test.testLogging.events("failed")
                test.testLogging.exceptionFormat = TestExceptionFormat.FULL
                test.testLogging.showStackTraces = true
            }
            // Every runtime module records its public ABI in api/ and checkKotlinAbi (part of check) fails when it changes:
            // SDKs and apps are compiled against the published binary, so a removed or changed entry point breaks them at
            // runtime. After a deliberate change, updateKotlinAbi rewrites the dumps for review.
            @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
            @Suppress("DEPRECATION_ERROR", "DEPRECATION")
            kotlin.abiValidation.enabled.set(true)
            // Eager, after evaluation: the KMP plugin configures these tasks late, and a lazy configureEach loses the flag.
            target.afterEvaluate {
                if (sdk.skipIosTestBinariesReason != null) {
                    IOS_TEST_TASKS.forEach { name -> target.tasks.findByName(name)?.enabled = false }
                }
                if (sdk.uncheckedAbiReason != null) {
                    listOf("checkKotlinAbi", "checkAndroidAbi", "checkLegacyAbi").forEach { name -> target.tasks.findByName(name)?.enabled = false }
                }
            }
        }
    }
    override fun isApplicable(kotlinCompilation: KotlinCompilation<*>) = true
    override fun getCompilerPluginId() = "com.lokalapps.sdk.core.logging"
    override fun getPluginArtifact() = SubpluginArtifact("com.lokalapps.sdk.core", "logging-compiler-plugin", CoreBuildVersions.core)
    override fun applyToCompilation(kotlinCompilation: KotlinCompilation<*>): Provider<List<SubpluginOption>> {
        val project = kotlinCompilation.target.project
        val extension = project.extensions.getByType(LokalLoggingExtension::class.java)
        return project.providers.provider {
            val identity = resolveSdkIdentity(project.group.toString(), project.providers.gradleProperty(NICKNAME_PROPERTY).orNull, project.path)
            listOf(SubpluginOption("sdkId", identity.id), SubpluginOption("nickname", identity.nickname),
                SubpluginOption("module", project.path), SubpluginOption("identifierEnabled", extension.identifierEnabled.get().toString()))
        }
    }
}
