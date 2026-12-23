import com.vanniktech.maven.publish.MavenPublishBaseExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import java.net.URLClassLoader
import java.util.ServiceLoader

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.maven.publish) apply false
}

allprojects {
    group = "com.lokalapps.sdk.core"
    version = providers.gradleProperty("coreSdkVersion").get()
}

// One release of Core as a Maven repository of its own, in a folder: every module, built and signed, laid out as
// group/artifact/version. `releaseArchive` zips it; .github/workflows/publish-core.yml attaches that file to the
// release on GitHub, and Lokal's Maven repository takes it from there after checking it.
val releaseRepository = layout.buildDirectory.dir("release-repository")

val cleanReleaseRepository = tasks.register<Delete>("cleanReleaseRepository") {
    description = "Empties the folder a release is built into."
    delete(releaseRepository)
}

val publishRelease = tasks.register("publishRelease") {
    group = "publishing"
    description = "Builds every published module into build/release-repository."
    dependsOn(cleanReleaseRepository)
}

tasks.register<Zip>("releaseArchive") {
    group = "publishing"
    description = "Zips the release into build/maven-repository.zip, as Lokal's Maven repository takes it."
    dependsOn(publishRelease)
    from(releaseRepository)
    // A list of one version, which would say this release is the only one. Lokal's repository writes its own.
    exclude("**/maven-metadata.xml*")
    archiveFileName.set("maven-repository.zip")
    destinationDirectory.set(layout.buildDirectory)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// What every published module ships, applied here so new modules inherit it: klibs that record source paths relative
// to this project rather than this machine's folders, and what a Maven repository's users expect of each publication:
// a sources jar, a javadoc jar (empty: the API's documentation is in the sources), a full POM, and a signature.
subprojects {
    // Multiplatform modules have no `test` task, so `./gradlew test` would skip their tests. This one runs every
    // target's: common, Android host and iOS simulator.
    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        tasks.register("test") {
            group = "verification"
            description = "Runs the tests of every target."
            dependsOn("allTests")
        }
    }
    tasks.withType<KotlinCompilationTask<*>>().configureEach {
        if (this !is KotlinJvmCompile) compilerOptions.freeCompilerArgs.add("-Xklib-relative-path-base=${rootDir}")
    }
    plugins.withId("maven-publish") {
        pluginManager.apply("com.vanniktech.maven.publish")
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "release"
                url = uri(releaseRepository)
            }
            // Core as an app's build would get it, for a test that resolves it the way an app does
            // (gradle-plugins/settings-plugin's OlderSdkSettingsClasspathTest). No release reads this folder.
            repositories.maven {
                name = "pluginTest"
                url = uri(rootProject.layout.buildDirectory.dir("plugin-test-repository"))
            }
        }
        // Each publication's own task too, or one asked for by name could run first and have its files cleaned away.
        tasks.matching { it.name.endsWith("ToReleaseRepository") }.configureEach { mustRunAfter(cleanReleaseRepository) }
        publishRelease.configure { dependsOn(tasks.matching { it.name == "publishAllPublicationsToReleaseRepository" }) }
        extensions.configure<MavenPublishBaseExtension> {
            // Signs when a key is given (signingInMemoryKey, or signing.keyId with a key ring file), so
            // publishToMavenLocal and publishRelease work on a machine without one. Lokal's Maven repository refuses
            // an unsigned release.
            if (providers.gradleProperty("signingInMemoryKey").isPresent || providers.gradleProperty("signing.keyId").isPresent) signAllPublications()
            pom {
                name.set(project.name)
                description.set("Lokal Core SDK: ${project.name}. Shared foundations for Lokal SDKs on Android and iOS.")
                inceptionYear.set("2026")
                url.set("https://github.com/lokal-app/lokal-core-mobile")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("lokal")
                        name.set("Lokal")
                        url.set("https://getlokalapp.com")
                    }
                }
                scm {
                    url.set("https://github.com/lokal-app/lokal-core-mobile")
                    connection.set("scm:git:https://github.com/lokal-app/lokal-core-mobile.git")
                    developerConnection.set("scm:git:ssh://git@github.com/lokal-app/lokal-core-mobile.git")
                }
            }
        }
    }
}

// Kotlin's ABI validation only sees the Android target that `androidTarget()` creates, not the one the KMP Android
// library plugin creates, so the Android dump in api/android/ is produced and checked here with Kotlin's own
// abi-tools engine, with the filters of the module's abiValidation block. checkKotlinAbi and updateKotlinAbi cover it,
// so each module still has one check and one update.
// SDKs get the same from the producer plugin (AndroidAbi.kt); Core can't apply its own producer plugin to itself.
val abiTools: Configuration by configurations.creating {
    isCanBeConsumed = false
    defaultDependencies { add(project.dependencies.create(libs.kotlin.abi.tools.get())) }
}

/** Runs abi-tools in its own classloader: its Kotlin is the producer's, not Gradle's. */
abstract class AndroidAbiTask : DefaultTask() {
    @get:Classpath abstract val abiTools: ConfigurableFileCollection

    protected fun <T> withAbiTools(block: (tools: Any, loader: ClassLoader) -> T): T {
        val loader = URLClassLoader(abiTools.files.map { it.toURI().toURL() }.toTypedArray(), null)
        val factoryType = Class.forName("org.jetbrains.kotlin.abi.tools.AbiToolsFactory", true, loader)
        val factory = ServiceLoader.load(factoryType, loader).single()
        return block(factoryType.getMethod("get").invoke(factory), loader)
    }
}

abstract class DumpAndroidAbi : AndroidAbiTask() {
    @get:Classpath abstract val classes: ConfigurableFileCollection
    @get:OutputFile abstract val dump: RegularFileProperty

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

subprojects {
    plugins.withId("com.android.kotlin.multiplatform.library") {
        val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
        val reference = layout.projectDirectory.file("api/android/${project.name}.api")
        val dump = tasks.register<DumpAndroidAbi>("dumpAndroidAbi") {
            description = "Dumps the public ABI of the Android target into the build directory."
            abiTools.from(rootProject.configurations.named("abiTools"))
            classes.from(kotlin.targets.getByName("android").compilations.getByName("main").output.classesDirs)
            this.dump.set(layout.buildDirectory.file("lokal/abi/android/${project.name}.api"))
        }
        // What the module's abiValidation block keeps in and leaves out, as Kotlin's own list follows it: API that only
        // Core's own modules use (permissions' @CoreModuleApi) is in neither. Asking for the block makes Kotlin
        // register its ABI tasks, so it's asked only of a module that turned validation on, once its script has run,
        // and outside the task's own setup, where Gradle refuses new tasks.
        afterEvaluate {
            if ("checkKotlinAbi" !in tasks.names) return@afterEvaluate
            @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
            val filters = kotlin.abiValidation.filters.let { listOf(it.include.byNames, it.exclude.byNames, it.include.annotatedWith, it.exclude.annotatedWith) }
            dump.configure {
                includedClasses.set(filters[0])
                excludedClasses.set(filters[1])
                includedAnnotatedWith.set(filters[2])
                excludedAnnotatedWith.set(filters[3])
            }
        }
        val check = tasks.register<CheckAndroidAbi>("checkAndroidAbi") {
            group = "verification"
            description = "Checks that the Android ABI matches api/android/."
            abiTools.from(rootProject.configurations.named("abiTools"))
            this.dump.set(dump.flatMap { it.dump })
            this.reference.set(reference)
            updateTask.set("${project.path}:updateKotlinAbi")
            // Run by name (`./gradlew checkAndroidAbi`, the half that needs no Mac), it skips what checkKotlinAbi skips.
            val validated = provider { "checkKotlinAbi" in tasks.names }
            onlyIf("the module has ABI validation on") { validated.get() }
        }
        val update = tasks.register<Copy>("updateAndroidAbi") {
            description = "Writes the Android ABI to api/android/."
            from(dump.flatMap { it.dump })
            into(reference.asFile.parentFile)
        }
        // Only modules with ABI validation enabled have these; the others never run the Android check either.
        tasks.matching { it.name == "checkKotlinAbi" }.configureEach { dependsOn(check) }
        tasks.matching { it.name == "updateKotlinAbi" }.configureEach { dependsOn(update) }
    }
}

// Kotlin's own message for a failed check says how to overwrite the lists and not what that means, which invites
// overwriting them to make the error go away. This says it, after that message, as the Android check above says it
// itself. In GitHub Actions it's an error on the run's page too.
subprojects {
    tasks.matching { it.name == "checkKotlinAbi" }.all {
        val check = this
        val explain = tasks.register("explainKotlinAbiFailure") {
            description = "Says what a failed checkKotlinAbi means."
            onlyIf("checkKotlinAbi failed") { check.state.failure != null }
            doLast {
                val message = "The public API of ${project.path} no longer matches its api/ files. An added line is fine: " +
                    "run ${project.path}:updateKotlinAbi and commit the files. A removed or changed line breaks SDKs " +
                    "already compiled against Core, so it can only go into the next major version: keep the old " +
                    "declaration, or see \"The public API\" in CONTRIBUTING.md."
                logger.error("\n$message\n")
                if (System.getenv("GITHUB_ACTIONS") == "true") println("::error title=Core's public API changed::$message")
            }
        }
        finalizedBy(explain)
    }
}
