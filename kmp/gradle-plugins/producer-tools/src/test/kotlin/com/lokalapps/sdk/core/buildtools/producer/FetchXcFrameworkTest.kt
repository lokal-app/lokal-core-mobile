package com.lokalapps.sdk.core.buildtools.producer

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class FetchXcFrameworkTest {
    @Test fun `installs versioned framework with intact symlink chain and executable mode`() = withTask { task, directory ->
        val framework = "Foo.xcframework/macos/Foo.framework"
        archive(task, directory,
            Entry("$framework/Headers", "Versions/Current/Headers", LINK),
            Entry("$framework/Foo", "Versions/Current/Foo", LINK),
            Entry("$framework/Versions/Current", "A", LINK),
            Entry("$framework/Versions/A/Headers/Foo.h", "// header"),
            Entry("$framework/Versions/A/Foo", "binary", EXECUTABLE),
        )
        task.fetch()
        val installed = task.outputDirectory.get().asFile.toPath().resolve("macos/Foo.framework")
        assertTrue(Files.isSymbolicLink(installed.resolve("Headers")))
        assertTrue(Files.isSymbolicLink(installed.resolve("Foo")))
        assertTrue(Files.isSymbolicLink(installed.resolve("Versions/Current")))
        assertEquals(Path.of("Versions/Current/Headers"), Files.readSymbolicLink(installed.resolve("Headers")))
        assertEquals("// header", Files.readString(installed.resolve("Headers/Foo.h")))
        assertEquals("binary", Files.readString(installed.resolve("Foo")))
        assertTrue(OWNER_EXECUTE in Files.getPosixFilePermissions(installed.resolve("Versions/A/Foo")))
        task.fetch()
        assertEquals("// header", Files.readString(installed.resolve("Headers/Foo.h")))
    }

    @Test fun `installs a directory by its archive path`() = withTask { task, directory ->
        val pod = "vendor-pod-1.0/Pod"
        archive(task, directory,
            Entry("$pod/VendorStandard.xcframework/Info.plist", "standard"),
            Entry("$pod/core/VendorCore.xcframework/Info.plist", "core"),
            Entry("$pod/core/Current", "VendorCore.xcframework", LINK),
            Entry("$pod/core/VendorCore.xcframework/bin", "binary", EXECUTABLE),
            Entry("vendor-pod-1.0/README.md", "readme"),
        )
        task.frameworkName.set(pod)
        task.fetch()
        val installed = task.outputDirectory.get().asFile.toPath()
        assertEquals("standard", Files.readString(installed.resolve("VendorStandard.xcframework/Info.plist")))
        assertEquals("core", Files.readString(installed.resolve("core/Current/Info.plist")))
        assertTrue(Files.isSymbolicLink(installed.resolve("core/Current")))
        assertTrue(OWNER_EXECUTE in Files.getPosixFilePermissions(installed.resolve("core/VendorCore.xcframework/bin")))
        assertFalse(Files.exists(installed.resolve("README.md")))
        archive(task, directory, Entry("$pod/../escape.txt", "escape"))
        assertFailsWith<IllegalStateException> { task.fetch() }
        assertFalse(task.temporaryDir.resolve("escape.txt").exists())
    }

    @Test fun `rejects ambiguous matches without replacing previous output`() = withTask { task, directory ->
        val previous = previousOutput(task)
        archive(task, directory,
            Entry("debug/Foo.xcframework/Info.plist", "debug"),
            Entry("release/Foo.xcframework/Info.plist", "release"),
        )
        val failure = assertFailsWith<IllegalStateException> { task.fetch() }
        assertTrue(failure.message.orEmpty().contains("found 2"))
        assertTrue(failure.message.orEmpty().contains("debug/Foo.xcframework"))
        assertTrue(failure.message.orEmpty().contains("release/Foo.xcframework"))
        assertEquals("previous", Files.readString(previous))
    }

    @Test fun `ignores macOS metadata and installs unique nested framework`() = withTask { task, directory ->
        archive(task, directory,
            Entry("__MACOSX/vendor/Foo.xcframework/._Info.plist", "metadata"),
            Entry("vendor/Foo.xcframework/Info.plist", "manifest"),
        )
        task.fetch()
        val installed = task.outputDirectory.get().asFile.toPath()
        assertEquals("manifest", Files.readString(installed.resolve("Info.plist")))
        assertFalse(Files.exists(installed.resolve("._Info.plist")))
    }

    @Test fun `reports missing framework without replacing previous output`() = withTask { task, directory ->
        val previous = previousOutput(task)
        archive(task, directory, Entry("Other.xcframework/Info.plist", "manifest"))
        val failure = assertFailsWith<IllegalStateException> { task.fetch() }
        assertTrue(failure.message.orEmpty().contains("found 0"))
        assertEquals("previous", Files.readString(previous))
    }

    @Test fun `rejects zip traversal without writing outside extraction`() = withTask { task, directory ->
        archive(task, directory, Entry("../escape.txt", "escape"))
        assertFailsWith<IllegalStateException> { task.fetch() }
        assertFalse(task.temporaryDir.resolve("escape.txt").exists())
    }

    @Test fun `rejects absolute and escaping relative links`() = withTask { task, directory ->
        val previous = previousOutput(task)
        val external = directory.resolve("outside.txt")
        Files.writeString(external, "outside")
        for (target in listOf(external.toString(), "../../outside.txt")) {
            archive(task, directory, Entry("Foo.xcframework/Headers", target, LINK))
            assertFailsWith<IllegalStateException> { task.fetch() }
            assertEquals("previous", Files.readString(previous))
            assertEquals("outside", Files.readString(external))
        }
    }

    @Test fun `rejects links outside the selected framework`() = withTask { task, directory ->
        val previous = previousOutput(task)
        archive(task, directory,
            Entry("outside.h", "external header"),
            Entry("Foo.xcframework/Headers", "../outside.h", LINK),
        )
        assertFailsWith<IllegalStateException> { task.fetch() }
        assertEquals("previous", Files.readString(previous))
    }

    @Test fun `rejects link chains escaping extraction and cleans them without following links`() = withTask { task, directory ->
        val external = task.temporaryDir.resolve("outside").toPath()
        Files.createDirectories(external)
        Files.writeString(external.resolve("keep.txt"), "outside")
        archive(task, directory,
            Entry("Foo.xcframework/Info.plist", "manifest"),
            Entry("Foo.xcframework/alias", ".", LINK),
            Entry("Foo.xcframework/Headers", "alias/../../outside", LINK),
        )
        assertFailsWith<IllegalStateException> { task.fetch() }
        archive(task, directory, Entry("Foo.xcframework/Info.plist", "valid"))
        task.fetch()
        assertEquals("outside", Files.readString(external.resolve("keep.txt")))
    }

    @Test fun `rejects entries beneath link paths before writing through a link`() = withTask { task, directory ->
        archive(task, directory,
            Entry("Foo.xcframework/Headers", "RealHeaders", LINK),
            Entry("Foo.xcframework/RealHeaders/Keep.h", "original"),
            Entry("Foo.xcframework/Headers/Injected.h", "injected"),
        )
        assertFailsWith<java.nio.file.FileAlreadyExistsException> { task.fetch() }
        assertFalse(task.outputDirectory.get().asFile.exists())
    }

    @Test fun `rejects checksum mismatch before replacing output`() = withTask { task, directory ->
        val previous = previousOutput(task)
        archive(task, directory, Entry("Foo.xcframework/Info.plist", "manifest"))
        val actual = task.checksum.get()
        task.checksum.set("0".repeat(64))
        val failure = assertFailsWith<IllegalStateException> { task.fetch() }
        assertTrue(failure.message.orEmpty().contains("expected ${"0".repeat(64)}, downloaded $actual"))
        assertEquals("previous", Files.readString(previous))
    }

    @Test fun `installs without a checksum when none is pinned`() = withTask { task, directory ->
        archive(task, directory, Entry("Foo.xcframework/Info.plist", "manifest"))
        task.checksum.set(null as String?)
        task.fetch()
        assertEquals("manifest", Files.readString(task.outputDirectory.get().asFile.toPath().resolve("Info.plist")))
    }

    @Test fun `checksum mismatch from HTTP is not retried and preserves previous output`() = withTask { task, directory ->
        val previous = previousOutput(task)
        archive(task, directory, Entry("Foo.xcframework/Info.plist", "manifest"))
        val payload = Files.readAllBytes(directory.resolve("vendor.zip"))
        val requests = AtomicInteger()
        withHttpServer({ exchange -> requests.incrementAndGet(); sendBytes(exchange, payload) }) { uri ->
            task.downloadUrl.set(uri.toString())
            task.checksum.set("0".repeat(64))
            assertFailsWith<IllegalStateException> { task.fetch() }
        }
        assertEquals(1, requests.get())
        assertEquals("previous", Files.readString(previous))
    }

    @Test fun `accepts uppercase checksum hex`() = withTask { task, directory ->
        archive(task, directory, Entry("Foo.xcframework/Info.plist", "manifest"))
        task.checksum.set(task.checksum.get().uppercase(java.util.Locale.ROOT))
        task.fetch()
        assertEquals("manifest", task.outputDirectory.get().asFile.resolve("Info.plist").readText())
    }

    @Test fun `rejects infinite timeout settings before requesting an archive`() = withTask { task, directory ->
        val previous = previousOutput(task)
        archive(task, directory, Entry("Foo.xcframework/Info.plist", "manifest"))
        val requests = AtomicInteger()
        withHttpServer({ exchange -> requests.incrementAndGet(); exchange.sendResponseHeaders(500, -1) }) { uri ->
            task.downloadUrl.set(uri.toString())
            task.readTimeoutMillis.set(0)
            val failure = assertFailsWith<IllegalArgumentException> { task.fetch() }
            assertTrue(failure.message.orEmpty().contains("readTimeoutMillis"))
        }
        assertEquals(0, requests.get())
        assertEquals("previous", Files.readString(previous))
    }

    private fun previousOutput(task: FetchXcFramework): Path {
        val directory = task.outputDirectory.get().asFile.toPath()
        Files.createDirectories(directory)
        return Files.writeString(directory.resolve("previous.txt"), "previous")
    }

    private fun archive(task: FetchXcFramework, directory: Path, vararg entries: Entry) {
        val archive = directory.resolve("vendor.zip")
        ZipArchiveOutputStream(archive.toFile()).use { zip ->
            for (entry in entries) {
                zip.putArchiveEntry(ZipArchiveEntry(entry.name).apply { unixMode = entry.mode })
                zip.write(entry.contents.toByteArray(Charsets.UTF_8))
                zip.closeArchiveEntry()
            }
        }
        task.downloadUrl.set(archive.toUri().toString())
        task.checksum.set(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive))
            .joinToString("") { "%02x".format(it) })
    }

    private fun withTask(block: (FetchXcFramework, Path) -> Unit) {
        val directory = Files.createTempDirectory("fetch-xcframework-test")
        try {
            assumeTrue(Files.getFileAttributeView(directory, PosixFileAttributeView::class.java) != null)
            val project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build()
            val task = project.tasks.register("fetchFramework", FetchXcFramework::class.java).get()
            task.frameworkName.set("Foo.xcframework")
            task.vendorVersion.set("1.0")
            task.outputDirectory.set(project.layout.buildDirectory.dir("vendor/Foo.xcframework"))
            block(task, directory)
        } finally {
            // Unlike File.deleteRecursively(), this traversal does not descend through links.
            Files.walk(directory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
            }
        }
    }

    private data class Entry(val name: String, val contents: String, val mode: Int = FILE)

    companion object {
        private const val FILE = 33188 // regular file, 0644
        private const val EXECUTABLE = 33261 // regular file, 0755
        private const val LINK = 41471 // symbolic link, 0777
    }
}
