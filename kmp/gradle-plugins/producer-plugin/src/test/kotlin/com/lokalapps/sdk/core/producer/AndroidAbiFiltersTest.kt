package com.lokalapps.sdk.core.producer

import com.lokalapps.sdk.core.producer.abifixture.Plain
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

/**
 * The Android API file follows the module's `abiValidation { filters { } }` block, as Kotlin's own file does: what an
 * SDK marks as its modules' own is in neither, so changing it doesn't read as a break. With no filters the file is
 * what it was before the dump took any.
 */
@OptIn(ExperimentalAbiValidation::class)
class AndroidAbiFiltersTest {
    private val fixture = "com/lokalapps/sdk/core/producer/abifixture"
    private val marker = "com.lokalapps.sdk.core.producer.abifixture.ModuleOnly"

    @Test fun withNoFiltersEveryDeclarationIsListed() {
        val text = dump {}
        listOf("Plain", "Marked", "Shown", "Half").forEach { assertContains(text, "class $fixture/$it ") }
        assertContains(text, "fun left ()V")
    }

    @Test fun whatAnExcludedAnnotationMarksIsLeftOutAndTheRestIsListed() {
        val text = dump { excludedAnnotatedWith.add(marker) }
        assertFalse("$fixture/Marked " in text, text)
        assertFalse("fun left ()V" in text, text)
        assertContains(text, "class $fixture/Plain ")
        assertContains(text, "fun kept ()V")
        // Nothing else moved: it's the unfiltered file without the marked class and the marked function.
        val expected = dump {}.split("\n\n").filterNot { "$fixture/Marked " in it }.joinToString("\n\n")
            .lines().filterNot { "fun left ()V" in it }.joinToString("\n")
        assertEquals(expected, text)
    }

    @Test fun anExcludedNameIsLeftOut() {
        val text = dump { excludedClasses.add("com.lokalapps.sdk.core.producer.abifixture.Pla*") }
        assertFalse("$fixture/Plain " in text, text)
        assertContains(text, "class $fixture/Marked ")
    }

    @Test fun onlyIncludedNamesAreListed() {
        val text = dump { includedClasses.add("com.lokalapps.sdk.core.producer.abifixture.Plain") }
        assertContains(text, "class $fixture/Plain ")
        listOf("Marked", "Shown", "Half").forEach { assertFalse("$fixture/$it " in text, text) }
    }

    @Test fun onlyWhatAnIncludedAnnotationMarksIsListed() {
        val text = dump { includedAnnotatedWith.add("com.lokalapps.sdk.core.producer.abifixture.Published") }
        assertContains(text, "class $fixture/Shown ")
        listOf("Plain", "Marked", "Half").forEach { assertFalse("$fixture/$it " in text, text) }
    }

    @Test fun theTaskTakesTheModulesFiltersEvenWhenTheyAreSetLater() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
        val filters = kotlin.abiValidation.filters
        val task = project.tasks.register("dumpAndroidAbi", DumpAndroidAbi::class.java) { it.follow(filters) }.get()
        assertEquals(List(4) { emptySet<String>() }, task.filterSets())

        kotlin.abiValidation.filters.include.byNames.add("a.Included")
        kotlin.abiValidation.filters.exclude.byNames.add("a.Excluded")
        kotlin.abiValidation.filters.include.annotatedWith.add("a.Shown")
        kotlin.abiValidation.filters.exclude.annotatedWith.add("a.Hidden")
        assertEquals(listOf(setOf("a.Included"), setOf("a.Excluded"), setOf("a.Shown"), setOf("a.Hidden")), task.filterSets())
    }

    private fun DumpAndroidAbi.filterSets() =
        listOf(includedClasses.get(), excludedClasses.get(), includedAnnotatedWith.get(), excludedAnnotatedWith.get())

    /** Dumps the fixture package's classes as the task does a module's, with the filters [configure] sets. */
    private fun dump(configure: DumpAndroidAbi.() -> Unit): String {
        val project: Project = ProjectBuilder.builder().build()
        val classes = File(Plain::class.java.protectionDomain.codeSource.location.toURI()).resolve(fixture)
        val output = project.layout.buildDirectory.file("android.api")
        val task = project.tasks.register("dumpAndroidAbi", DumpAndroidAbi::class.java) {
            it.abiTools.from(System.getProperty("abiToolsClasspath").split(File.pathSeparator))
            it.classes.from(classes)
            it.dump.set(output)
            it.configure()
        }.get()
        output.get().asFile.parentFile.mkdirs()
        task.dump()
        return output.get().asFile.readText()
    }
}
