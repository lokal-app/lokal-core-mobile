package com.lokalapps.sdk.core.producer

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.abi.AbiFiltersSpec
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation
import java.io.File
import java.net.URLClassLoader
import java.util.ServiceLoader

/**
 * Kotlin's ABI validation only sees the Android target that `androidTarget()` creates, not the one the KMP Android
 * library plugin creates. So a module that checks its ABI gets the Android dump in `api/android/<module>.api` produced
 * and checked here, with Kotlin's own abi-tools engine, inside `checkKotlinAbi` and `updateKotlinAbi`. It follows the
 * module's `abiValidation { filters { } }` block, as Kotlin's own dump does, so one setting says what both files leave
 * out. Core's root build does the same for Core's modules.
 */
@OptIn(ExperimentalAbiValidation::class)
internal fun Project.registerAndroidAbiTasks(kotlinVersion: String) {
    plugins.withId("com.android.kotlin.multiplatform.library") {
        val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
        val abiTools = configurations.detachedConfiguration(dependencies.create("org.jetbrains.kotlin:abi-tools:$kotlinVersion"))
        val reference = layout.projectDirectory.file("api/android/${project.name}.api")
        // Read here, not in the task's own setup: asking for the block makes Kotlin register its tasks, which Gradle
        // refuses while it configures another.
        val filters = kotlin.abiValidation.filters
        val dump = tasks.register("dumpAndroidAbi", DumpAndroidAbi::class.java) { task ->
            task.description = "Dumps the public ABI of the Android target into the build directory."
            task.abiTools.from(abiTools)
            task.classes.from(provider { kotlin.targets.getByName("android").compilations.getByName("main").output.classesDirs })
            task.dump.set(layout.buildDirectory.file("lokal/abi/android/${project.name}.api"))
            task.follow(filters)
        }
        val check = tasks.register("checkAndroidAbi", CheckAndroidAbi::class.java) { task ->
            task.group = "verification"
            task.description = "Checks that the Android ABI matches api/android/."
            task.abiTools.from(abiTools)
            task.dump.set(dump.flatMap { it.dump })
            task.reference.set(reference)
            task.updateTask.set("${project.path}:updateKotlinAbi")
        }
        val update = tasks.register("updateAndroidAbi", Copy::class.java) { task ->
            task.description = "Writes the Android ABI to api/android/."
            task.from(dump.flatMap { it.dump })
            task.into(reference.asFile.parentFile)
        }
        // Only modules with ABI validation enabled have these; the others never run the Android check either.
        tasks.matching { it.name == "checkKotlinAbi" }.configureEach { it.dependsOn(check) }
        tasks.matching { it.name == "updateKotlinAbi" }.configureEach { it.dependsOn(update) }
    }
}

/** What the module's `abiValidation` block keeps in and leaves out, read when the task runs: the block may come later. */
@OptIn(ExperimentalAbiValidation::class)
internal fun DumpAndroidAbi.follow(filters: AbiFiltersSpec) {
    includedClasses.set(filters.include.byNames)
    excludedClasses.set(filters.exclude.byNames)
    includedAnnotatedWith.set(filters.include.annotatedWith)
    excludedAnnotatedWith.set(filters.exclude.annotatedWith)
}

/** Runs abi-tools in its own classloader: its Kotlin is the SDK's, not Gradle's. */
@DisableCachingByDefault(because = "A sub-second dump of local class files; caching would cost more than it saves")
abstract class AndroidAbiTask : DefaultTask() {
    @get:Classpath abstract val abiTools: ConfigurableFileCollection

    protected fun <T> withAbiTools(block: (tools: Any, loader: ClassLoader) -> T): T {
        val loader = URLClassLoader(abiTools.files.map { it.toURI().toURL() }.toTypedArray(), null)
        val factoryType = Class.forName("org.jetbrains.kotlin.abi.tools.AbiToolsFactory", true, loader)
        val factory = ServiceLoader.load(factoryType, loader).single()
        return block(factoryType.getMethod("get").invoke(factory), loader)
    }
}

@DisableCachingByDefault(because = "A sub-second dump of local class files; caching would cost more than it saves")
abstract class DumpAndroidAbi : AndroidAbiTask() {
    @get:Classpath abstract val classes: ConfigurableFileCollection
    @get:org.gradle.api.tasks.OutputFile abstract val dump: RegularFileProperty

    // Kotlin's four filters, each empty unless the module sets it. Inputs, so a changed filter runs the dump again.
    @get:Input abstract val includedClasses: SetProperty<String>
    @get:Input abstract val excludedClasses: SetProperty<String>
    @get:Input abstract val includedAnnotatedWith: SetProperty<String>
    @get:Input abstract val excludedAnnotatedWith: SetProperty<String>

    @TaskAction fun dump() = withAbiTools { tools, loader ->
        val filtersType = Class.forName("org.jetbrains.kotlin.abi.tools.AbiFilters", true, loader)
        val filters = filtersType.constructors.single().newInstance(
            includedClasses.get().toSet(), excludedClasses.get().toSet(), includedAnnotatedWith.get().toSet(), excludedAnnotatedWith.get().toSet(),
        )
        val text = StringBuilder()
        tools.javaClass.getMethod("printJvmDump", Appendable::class.java, Iterable::class.java, filtersType)
            .invoke(tools, text, classes.asFileTree.files, filters)
        dump.get().asFile.writeText(text.toString())
    }
}

@DisableCachingByDefault(because = "A comparison with no output to cache")
abstract class CheckAndroidAbi : AndroidAbiTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val dump: RegularFileProperty
    @get:Internal abstract val reference: RegularFileProperty
    @get:Input abstract val updateTask: Property<String>

    @TaskAction fun check() {
        val expected = reference.get().asFile
        check(expected.isFile) { "No Android ABI reference at $expected. Run ${updateTask.get()} and commit it." }
        val actual = dump.get().asFile
        if (expected.readText() == actual.readText()) return
        val diff = withAbiTools { tools, _ ->
            tools.javaClass.getMethod("filesDiff", File::class.java, File::class.java).invoke(tools, expected, actual) as String
        }
        throw GradleException("Android ABI of ${project.path} changed. Review the diff; a removed or changed line breaks SDKs " +
            "compiled against the old version. After a deliberate change, run ${updateTask.get()}.\n$diff")
    }
}
