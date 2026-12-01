package com.lokalapps.sdk.core.buildtools.producer

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class FrameworkInstallationTest {
    @Test fun `copy failure preserves previous output and removes staging`() = withDirectories { root, source, destination ->
        assertFailsWith<IOException> {
            installFramework(source, destination, copy = { _, staged ->
                Files.writeString(staged.resolve("partial.txt"), "partial")
                throw IOException("disk full")
            })
        }
        assertEquals("previous", Files.readString(destination.resolve("previous.txt")))
        assertEquals(listOf("installed", "source"), children(root))
    }

    @Test fun `promotion failure restores previous output`() = withDirectories { root, source, destination ->
        assertFailsWith<IOException> {
            installFramework(source, destination, move = { from, to ->
                if (from.fileName.toString().contains(".staging-")) throw IOException("promotion failed")
                Files.move(from, to)
            })
        }
        assertEquals("previous", Files.readString(destination.resolve("previous.txt")))
        assertFalse(Files.exists(destination.resolve("new.txt")))
        assertEquals(listOf("installed", "source"), children(root))
    }

    @Test fun `failure to back up the previous output leaves it untouched`() = withDirectories { root, source, destination ->
        assertFailsWith<IOException> {
            installFramework(source, destination, move = { _, _ -> throw IOException("backup move failed") })
        }
        assertEquals("previous", Files.readString(destination.resolve("previous.txt")))
        assertEquals(listOf("installed", "source"), children(root))
    }

    @Test fun `rollback failure retains the backup and explains its location`() = withDirectories { root, source, destination ->
        val failure = assertFailsWith<IOException> {
            installFramework(source, destination, move = { from, to ->
                if (to == destination) throw IOException("destination unavailable")
                Files.move(from, to)
            })
        }
        val backup = Files.list(root).use { paths ->
            paths.filter { it.fileName.toString().contains(".backup-") }.findFirst().orElseThrow()
        }
        assertEquals("previous", Files.readString(backup.resolve("previous/previous.txt")))
        assertTrue(failure.message.orEmpty().contains(backup.toString()))
    }

    @Test fun `successful replacement does not follow old output symlinks`() = withDirectories { root, source, destination ->
        val external = Files.createDirectory(root.resolve("external"))
        Files.writeString(external.resolve("keep.txt"), "external")
        Files.createSymbolicLink(destination.resolve("Headers"), external)
        installFramework(source, destination)
        assertEquals("new", Files.readString(destination.resolve("new.txt")))
        assertFalse(Files.exists(destination.resolve("previous.txt")))
        assertEquals("external", Files.readString(external.resolve("keep.txt")))
        assertEquals(listOf("external", "installed", "source"), children(root))
    }

    private fun children(root: Path): List<String> = Files.list(root).use { paths ->
        paths.map { it.fileName.toString() }.sorted().toArray().map { it as String }
    }

    private fun withDirectories(block: (Path, Path, Path) -> Unit) {
        val root = Files.createTempDirectory("framework-install-test")
        try {
            val source = Files.createDirectory(root.resolve("source"))
            Files.writeString(source.resolve("new.txt"), "new")
            val destination = Files.createDirectory(root.resolve("installed"))
            Files.writeString(destination.resolve("previous.txt"), "previous")
            block(root, source, destination)
        } finally { deleteTree(root) }
    }
}
