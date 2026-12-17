package com.lokalapps.sdk.core.buildtools.producer

import org.apache.commons.compress.archivers.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.work.DisableCachingByDefault
import java.net.URI
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

/**
 * Producer-only headers/frameworks, kept under build/ and never published with the SDK. The zip at [downloadUrl] holds
 * the directory [frameworkName] names: a name such as `Foo.xcframework`, matched at any depth and required to be unique,
 * or a path inside the archive such as `vendor-1.2.0/Pod`, for a directory that holds several frameworks or sits under
 * a versioned root. Vendors that publish tarballs usually publish a zip too (GitHub tags: `/zip/refs/tags/<tag>`).
 *
 * [checksum], a SHA-256 hex digest, is optional. The archive only feeds cinterop headers, which never ship in the klib;
 * the vendor framework an app links is verified by the host's SwiftPM. So a pin here buys reproducibility (the same
 * bytes on every machine, and a loud failure when a vendor re-uploads a version), not security. The task always logs
 * the digest it computed, so a build log records what a published klib was compiled against and a pin can be copied
 * from it. When set, a mismatch fails before anything is installed.
 */
@DisableCachingByDefault(because = "Gradle's build cache does not preserve framework symbolic links")
abstract class FetchXcFramework : DefaultTask() {
    @get:Input abstract val downloadUrl: Property<String>
    @get:Input @get:Optional abstract val checksum: Property<String>
    @get:Input abstract val frameworkName: Property<String>
    @get:Input abstract val vendorVersion: Property<String>
    @get:Input abstract val connectTimeoutMillis: Property<Int>
    @get:Input abstract val readTimeoutMillis: Property<Int>
    @get:Input abstract val downloadTimeoutMillis: Property<Int>
    @get:Input abstract val maxDownloadAttempts: Property<Int>
    @get:Input abstract val retryDelayMillis: Property<Int>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    init {
        connectTimeoutMillis.convention(30_000)
        readTimeoutMillis.convention(120_000)
        downloadTimeoutMillis.convention(900_000)
        // Waits of 2, 4, 8 and 16 seconds: 30 in all, so a server or network that's away for a moment doesn't fail a build.
        maxDownloadAttempts.convention(5)
        retryDelayMillis.convention(2_000)
    }

    @TaskAction fun fetch() {
        val expectedChecksum = checksum.orNull?.trim()?.lowercase(java.util.Locale.ROOT)
        require(expectedChecksum == null || expectedChecksum.matches(Regex("[0-9a-f]{64}"))) { "checksum must be a SHA-256 hex digest" }
        val archive = temporaryDir.resolve("framework.zip")
        val options = FrameworkDownloadOptions(connectTimeoutMillis.get(), readTimeoutMillis.get(),
            downloadTimeoutMillis.get(), maxDownloadAttempts.get(), retryDelayMillis.get())
        logger.lifecycle("Fetching {} {}", frameworkName.get(), vendorVersion.get())
        downloadFrameworkArchive(URI(downloadUrl.get()), archive.toPath(), options) { attempt, delay, reason ->
            logger.lifecycle("Retrying {} {} (attempt {}/{}, waiting {} ms): {}",
                frameworkName.get(), vendorVersion.get(), attempt, options.maxAttempts, delay, reason)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val length = input.read(buffer)
                if (length < 0) break
                digest.update(buffer, 0, length)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        logger.lifecycle("Fetched {} {}: sha256 {}", frameworkName.get(), vendorVersion.get(), actual)
        check(expectedChecksum == null || actual == expectedChecksum) {
            "Checksum mismatch for ${frameworkName.get()} ${vendorVersion.get()}: expected $expectedChecksum, downloaded $actual"
        }
        val extracted = temporaryDir.resolve("extracted").toPath()
        deleteTree(extracted)
        Files.createDirectories(extracted)
        val links = mutableListOf<Pair<Path, Path>>()
        ZipFile.builder().setFile(archive).get().use { zip ->
            for (entry in zip.entries) {
                val target = extracted.resolve(entry.name).normalize()
                check(target.startsWith(extracted)) { "Invalid archive entry" }
                when {
                    entry.isUnixSymlink -> {
                        val linkTarget = extracted.fileSystem.getPath(zip.getUnixSymlink(entry))
                        check(!linkTarget.isAbsolute && target.parent.resolve(linkTarget).normalize().startsWith(extracted)) {
                            "Invalid archive symbolic link: ${entry.name}"
                        }
                        // Finish all writes and parent creation before introducing any links.
                        Files.createDirectories(target.parent)
                        links += target to linkTarget
                    }
                    entry.isDirectory -> Files.createDirectories(target)
                    else -> {
                        Files.createDirectories(target.parent)
                        zip.getInputStream(entry).use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
                        if (entry.unixMode != 0 && Files.getFileAttributeView(target, PosixFileAttributeView::class.java) != null) {
                            val permissions = PosixFilePermission.values().filterIndexed { index, _ ->
                                entry.unixMode and (1 shl (8 - index)) != 0
                            }.toSet()
                            Files.setPosixFilePermissions(target, permissions)
                        }
                    }
                }
            }
        }
        links.forEach { (path, target) -> Files.createSymbolicLink(path, target) }
        links.forEach { (path, _) -> validateLink(path, extracted) }
        val wanted = frameworkName.get().trim('/')
        val source = Files.walk(extracted).use { paths ->
            val matches = paths.filter {
                val relative = extracted.relativize(it)
                val name = if ('/' in wanted) relative.joinToString("/") else it.fileName?.toString()
                name == wanted && Files.isDirectory(it, NOFOLLOW_LINKS) && relative.none { part -> part.toString() == "__MACOSX" }
            }.sorted().toArray().map { it as Path }
            check(matches.size == 1) {
                "Expected exactly one ${frameworkName.get()} in archive, found ${matches.size}: " +
                    matches.joinToString { extracted.relativize(it).toString() }
            }
            matches.single()
        }
        // Links must also remain valid after only this framework is installed.
        links.filter { (path, _) -> path.startsWith(source) }.forEach { (path, _) -> validateLink(path, source) }
        installFramework(source, outputDirectory.get().asFile.toPath())
    }
}

private fun validateLink(path: Path, root: Path) {
    val resolved = try {
        path.toRealPath()
    } catch (failure: IOException) {
        throw IllegalStateException("Invalid archive symbolic link: $path", failure)
    }
    check(resolved.startsWith(root.toRealPath())) { "Archive symbolic link escapes framework: $path" }
}
