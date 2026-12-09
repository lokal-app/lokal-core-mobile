package com.lokalapps.sdk.core.buildtools.usage

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ArtifactCollection
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

/** `fail` (the default) stops the build on what's missing, `warn` logs it and goes on, `off` checks nothing. */
const val API_CHECK_PROPERTY = "lokal.core.apiCheck"

const val CORE_GROUP = "com.lokalapps.sdk.core"

/**
 * How an app gets past a report, in the words of where the app sets it. A React Native app has no gradle.properties of
 * its own: Core's config plugin writes the builds' properties from app.json at prebuild.
 */
enum class Workaround(internal val setting: String, internal val place: String) {
    GRADLE("$API_CHECK_PROPERTY=warn", "gradle.properties"),
    APP_JSON("\"nativeApiCheck\": \"warn\"", "@lokal-dev/react-native-core's options in app.json"),
}

/** Set by Core's React Native config plugin, with [API_CHECK_PROPERTY], when the setting comes from app.json. */
const val API_CHECK_FROM_APP_JSON_PROPERTY = "lokalApiCheckFromAppJson"

/** Where this build's [API_CHECK_PROPERTY] is set. */
fun Project.coreApiWorkaround(): Workaround =
    if (providers.gradleProperty(API_CHECK_FROM_APP_JSON_PROPERTY).orNull?.trim() == "true") Workaround.APP_JSON else Workaround.GRADLE

/** What going on past a report of this check does to the app, for the messages that name the workaround. */
enum class Danger(internal val headline: String, internal val consequence: String) {
    CRASH("THIS APP WILL CRASH", "it WILL CRASH for users when it reaches the code above"),
    APP_STORE_REJECTION("APP STORE CONNECT WILL REJECT THIS APP", "App Store Connect WILL REJECT it"),
}

/**
 * [message], a failure of this check, with how to build anyway. The check reads compiled libraries, and a report it
 * gets wrong mustn't leave an app that is fine unable to build; but the way past it also gets past a real report, so
 * it's named for what it is.
 */
internal fun withWayOut(message: String, danger: Danger = Danger.CRASH, workaround: Workaround = Workaround.GRADLE) =
    "$message\n\n☠️  DANGEROUS WORKAROUND: ${workaround.setting} in ${workaround.place} builds the app anyway, and " +
        "${danger.consequence}.\n    Only set it if you are sure this report is wrong, and tell the Lokal Core team."

/** [message] as it's logged when the build has the workaround set and goes on: made hard to scroll past. */
internal fun dangerousWarning(message: String, danger: Danger = Danger.CRASH, workaround: Workaround = Workaround.GRADLE): String {
    // The banner sits two lines down, level with the skull's eyes.
    val beside = listOf("", "") + DANGER_BANNER + listOf("", danger.headline, "${workaround.setting} is a dangerous workaround")
    val art = SKULL.mapIndexed { line, skull -> (skull.padEnd(SKULL_WIDTH) + beside.getOrElse(line) { "" }).trimEnd() }
    return art.joinToString("\n") + "\n\n${workaround.setting} is set, so the build goes on with a known problem in it.\n\n$message\n\n" +
        "Do not ship this build. Remove ${workaround.setting} from ${workaround.place} once the app's Core or the SDK is fixed."
}

// Plain characters, so they read the same in a terminal, a CI log and Xcode's build log.
private val SKULL = """
     ______
  .-"      "-.
 /            \
|              |
|,  .-.  .-.  ,|
| )(__/  \__)( |
|/     /\     \|
(_     ^^     _)
 \__|IIIIII|__/
  | \IIIIII/ |
  \          /
   `--------`
""".trim('\n').lines()
private const val SKULL_WIDTH = 20
private val DANGER_BANNER = """
 ____    _    _   _  ____ _____ ____
|  _ \  / \  | \ | |/ ___| ____|  _ \
| | | |/ _ \ |  \| | |  _|  _| | |_) |
| |_| / ___ \| |\  | |_| | |___|  _ <
|____/_/   \_\_| \_|\____|_____|_| \_\
""".trim('\n').lines()

/** What [API_CHECK_PROPERTY] is set to in this build. */
fun Project.coreApiCheckMode(): String {
    val mode = providers.gradleProperty(API_CHECK_PROPERTY).orNull?.trim()?.lowercase() ?: "fail"
    require(mode in setOf("warn", "fail", "off")) { "$API_CHECK_PROPERTY is \"$mode\"; it takes warn, fail or off." }
    return mode
}

/**
 * Checks, before each Android variant of this project compiles, that every library built on Lokal Core finds what it
 * uses of Core in the app's Core, [coreVersion]: see [missingCoreApi]. Both of Core's host plugins call this for the
 * project they're applied to, and Core's settings plugin for every Android app module, whose classpath is the whole
 * app; a project gets the check once, whoever asks first. [androidPlugins] are the Android plugins to wait for.
 */
fun Project.registerCoreApiCheck(coreVersion: String, androidPlugins: List<String> = ANDROID_PLUGINS) {
    val mode = coreApiCheckMode()
    if (mode == "off") return
    var registered = false
    androidPlugins.forEach { plugin ->
        plugins.withId(plugin) {
            if (registered) return@withId
            registered = true
            // Android's main runtime classpaths: debugRuntimeClasspath and so on, or androidRuntimeClasspath for a
            // Kotlin Multiplatform Android library. A test classpath only adds test libraries to one of these.
            configurations.matching { it.name.endsWith(RUNTIME_CLASSPATH) && !it.name.contains("Test") && it.isCanBeResolved }.all { classpath ->
                val variant = classpath.name.removeSuffix(RUNTIME_CLASSPATH)
                val taskName = "lokalCheckCoreApi" + variant.replaceFirstChar { it.uppercase() }
                if (taskName in tasks.names) return@all
                val check = tasks.register(taskName, CheckCoreApi::class.java) { task ->
                    task.group = "verification"
                    task.description = "Checks that Lokal SDKs find the Lokal Core API they use in the app's Core ($variant)."
                    val artifacts = classpath.classJars()
                    task.classpath.from(artifacts.artifactFiles)
                    task.artifacts.set(artifacts.describe())
                    task.root.set(classpath.incoming.resolutionResult.rootComponent)
                    task.coreVersion.set(coreVersion)
                    task.failOnMissing.set(mode == "fail")
                    task.workaround.set(coreApiWorkaround())
                    // The workaround's warning shows on every build, not once for each change of the libraries.
                    task.outputs.upToDateWhen { mode != "warn" }
                    task.report.set(layout.buildDirectory.file("lokal/core-api-check/$variant.txt"))
                }
                val hooks = setOf("pre${variant.replaceFirstChar { it.uppercase() }}Build", "pre${variant.replaceFirstChar { it.uppercase() }}MainBuild")
                tasks.matching { it.name in hooks }.configureEach { it.dependsOn(check) }
            }
        }
    }
}

/** Each artifact's file and, for a published library, its coordinates, separated by a tab. */
fun ArtifactCollection.describe(): Provider<List<String>> = resolvedArtifacts.map { resolved ->
    resolved.map { it.file.absolutePath + SEPARATOR + ((it.id.componentIdentifier as? ModuleComponentIdentifier)?.displayName ?: "") }
}

/** The compiled classes of everything on this classpath, with each Android library's classes taken out of its AAR. */
private fun Configuration.classJars() = incoming.artifactView { view ->
    view.attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "android-classes-jar")
    // A library with no classes to offer in this form is left out, not an error.
    view.lenient(true)
}.artifacts

@DisableCachingByDefault(because = "Reads class names from jars already on disk; fetching a cached result would cost more")
abstract class CheckCoreApi : DefaultTask() {
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    /** Each artifact's file and, for a published library, its coordinates. */
    @get:Input abstract val artifacts: ListProperty<String>
    @get:Input abstract val root: Property<ResolvedComponentResult>
    @get:Input abstract val coreVersion: Property<String>
    @get:Input abstract val failOnMissing: Property<Boolean>
    @get:Input abstract val workaround: Property<Workaround>
    @get:OutputFile abstract val report: RegularFileProperty

    init { workaround.convention(Workaround.GRADLE) }

    @TaskAction fun check() {
        val built = librariesBuiltOnCore(root.get())
        val libraries = artifacts.get().map { it.split(SEPARATOR) }.filter { it[1] in built }.map { Library(it[1], File(it[0])) }
        val missing = missingCoreApi(classpath.files, libraries)
        val message = if (missing.isEmpty()) null else missingCoreApiMessage(coreVersion.get(), missing)
        val checked = "Libraries built on Lokal Core, checked against Core ${coreVersion.get()}:\n" + libraries.joinToString("") { "- ${it.name}\n" }
        report.get().asFile.writeText(checked + (message ?: "Nothing they use is missing.") + "\n")
        if (message == null) return
        if (failOnMissing.get()) throw GradleException(withWayOut(message, workaround = workaround.get()))
        logger.warn(dangerousWarning(message, workaround = workaround.get()))
    }
}

/**
 * The published libraries that depend on Core, directly or through another library: only those can have been compiled
 * against it. Core's own modules aren't among them, and neither are the build's own projects, which compile against
 * the app's Core and so can't use what it lacks.
 */
internal fun librariesBuiltOnCore(root: ResolvedComponentResult): Set<String> {
    val users = HashMap<ResolvedComponentResult, MutableList<ResolvedComponentResult>>()
    val all = LinkedHashSet<ResolvedComponentResult>()
    val pending = ArrayDeque(listOf(root))
    while (pending.isNotEmpty()) {
        val component = pending.removeFirst()
        if (!all.add(component)) continue
        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { dependency ->
            users.getOrPut(dependency.selected) { ArrayList() } += component
            pending += dependency.selected
        }
    }
    val onCore = HashSet<ResolvedComponentResult>()
    pending += all.filter { it.isCore() }
    while (pending.isNotEmpty()) {
        users[pending.removeFirst()].orEmpty().filter { onCore.add(it) }.forEach { pending += it }
    }
    return onCore.filterNot { it.isCore() }.mapNotNull { (it.id as? ModuleComponentIdentifier)?.displayName }.toSet()
}

private fun ResolvedComponentResult.isCore() = moduleVersion?.group == CORE_GROUP && id is ModuleComponentIdentifier

const val ANDROID_APPLICATION_PLUGIN = "com.android.application"
private val ANDROID_PLUGINS = listOf(ANDROID_APPLICATION_PLUGIN, "com.android.library", "com.android.kotlin.multiplatform.library")
private const val RUNTIME_CLASSPATH = "RuntimeClasspath"
internal const val SEPARATOR = "\t"
