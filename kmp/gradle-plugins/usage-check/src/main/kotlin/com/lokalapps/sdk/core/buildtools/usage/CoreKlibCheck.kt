package com.lokalapps.sdk.core.buildtools.usage

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * The iOS side of the check: for one Kotlin/Native target, every library built on Lokal Core has to find what it uses
 * of Core among what the app's libraries declare. Kotlin's own `klib` tool, from the Kotlin/Native distribution the
 * build already uses, reads each library; see [missingCoreSignatures].
 */
@DisableCachingByDefault(because = "Reads libraries already on disk; fetching a cached result would cost more")
abstract class CheckCoreApiKlibs : DefaultTask() {
    @get:Classpath abstract val klibs: ConfigurableFileCollection
    /** Each library's file and, for a published one, its coordinates, separated by a tab. */
    @get:Input abstract val artifacts: ListProperty<String>
    @get:Input abstract val root: Property<ResolvedComponentResult>
    /** The Kotlin/Native distribution: the folder with `konan/lib` in it. */
    @get:Input abstract val kotlinNativeHome: Property<String>
    @get:Input abstract val coreVersion: Property<String>
    @get:Input abstract val failOnMissing: Property<Boolean>
    @get:Input abstract val workaround: Property<Workaround>
    /** Core's optional modules: each one's artifact, to the Info.plist keys it needs. */
    @get:Input abstract val optionalModules: MapProperty<String, List<String>>
    /** The optional modules SDKs and `corePermissions(...)` listed, which Core's host plugin set up. */
    @get:Input abstract val listedOptionalModules: SetProperty<String>
    @get:OutputFile abstract val report: RegularFileProperty

    init { workaround.convention(Workaround.GRADLE) }

    @TaskAction fun check() {
        // An optional module nothing listed has its API in the app without its Info.plist description.
        val unlisted = unlistedOptionalModules(dependencyGraph(root.get()), optionalModules.get(), listedOptionalModules.get())
        if (unlisted.isNotEmpty()) {
            val message = unlistedOptionalModulesMessage(unlisted, optionalModules.get())
            if (failOnMissing.get()) throw GradleException(withWayOut(message, Danger.APP_STORE_REJECTION, workaround.get()))
            logger.warn(dangerousWarning(message, Danger.APP_STORE_REJECTION, workaround.get()))
        }
        val home = File(kotlinNativeHome.get())
        val tool = File(home, "konan/lib/kotlin-native-compiler-embeddable.jar")
        if (!tool.isFile) {
            // The task runs after Kotlin downloads its distribution, so this is the distribution being somewhere
            // this plugin didn't look. Going on would leave iOS unchecked without anyone noticing.
            val message = "Lokal Core's API check for iOS can't run: Kotlin's klib tool isn't at $tool. " +
                "Set kotlin.native.home in gradle.properties to the Kotlin/Native distribution this build uses"
            report.get().asFile.writeText("$message.\n")
            if (failOnMissing.get()) throw GradleException("$message, or ${workaround.get().setting} in ${workaround.get().place} to build without this check.")
            logger.warn("$message.")
            return
        }
        val built = librariesBuiltOnCore(root.get())
        val published = artifacts.get().map { it.split(SEPARATOR) }.filter { it[1].isNotEmpty() }
        // A cinterop library holds bindings to native code and no Kotlin code to look through.
            .filterNot { File(it[0]).name.contains("cinterop", ignoreCase = true) }
        val core = published.filter { it[1].startsWith("$CORE_GROUP:") }
        val libraries = published.filter { it[1] in built }

        val pool = Executors.newFixedThreadPool(4)
        val dumps = try {
            val jobs = (core.map { it[0] to "dump-abi" } + (core + libraries).map { it[0] to "dump-ir-signatures" })
                .associateWith { (klib, command) -> pool.submit(Callable { klibTool(home, tool, command, klib) }) }
            jobs.mapValues { it.value.get() }
        } finally {
            pool.shutdown()
        }
        val unread = (core + libraries).filter { dumps[it[0] to "dump-ir-signatures"] == null }.map { it[1] }
        if (unread.isNotEmpty()) logger.warn("Lokal Core's API check for iOS couldn't read: ${unread.joinToString()}.")

        fun signatures(artifact: List<String>) = dumps[artifact[0] to "dump-ir-signatures"]?.let { KlibSignatures.ofIrSignatures(it) }
        val available = core.mapNotNull { dumps[it[0] to "dump-abi"] }.map { KlibSignatures.ofAbi(it) } + (core + libraries).mapNotNull { signatures(it) }
        val missing = missingCoreSignatures(available, libraries.mapNotNull { artifact -> signatures(artifact)?.let { artifact[1] to it } }.toMap())
        val message = if (missing.isEmpty()) null else missingCoreApiMessage(coreVersion.get(), missing)
        val checked = "Libraries built on Lokal Core, checked against Core ${coreVersion.get()}:\n" + libraries.joinToString("") { "- ${it[1]}\n" }
        report.get().asFile.writeText(checked + (message ?: "Nothing they use is missing.") + "\n")
        if (message == null) return
        if (failOnMissing.get()) throw GradleException(withWayOut(message, workaround = workaround.get()))
        logger.warn(dangerousWarning(message, workaround = workaround.get()))
    }

    /** Runs Kotlin's `klib` tool as its own launcher script does; null when it can't read the library. */
    private fun klibTool(home: File, tool: File, command: String, klib: String): String? {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val output = File.createTempFile("lokal-klib", ".txt", temporaryDir)
        try {
            val process = ProcessBuilder(
                java, "-Dkonan.home=${home.path}", "-cp", tool.path, "org.jetbrains.kotlin.cli.utilities.MainKt",
                "klib", command, klib, "-signature-version", "2",
            ).redirectOutput(output).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            return if (process.waitFor() == 0) output.readText() else null
        } finally {
            output.delete()
        }
    }
}
