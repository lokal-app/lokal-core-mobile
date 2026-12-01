package com.lokalapps.sdk.core.buildtools.usage

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.tools.ToolProvider
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each test compiles a small Core, compiles an SDK against it, then checks the SDK against a Core that differs. The
 * sources are Java; a compiled Kotlin class names what it uses in the same way.
 */
class CoreUsageTest {
    private val root: File = Files.createTempDirectory("lokal-core-usage-test").toFile()
    @AfterTest fun cleanUp() { root.deleteRecursively() }

    private val log = "Log" to """
        package com.lokalapps.sdk.core.logging;
        public class Log {
            public static final Log INSTANCE = new Log();
            public Log() {}
            public Log(String tag) {}
            public void info(String message) {}
            public int level(Level level, long since) { return 0; }
            public enum Level { DEBUG, INFO }
            public interface Listener { void onLog(String message); default void onClear() {} }
        }
    """
    private val sdk = "Sdk" to """
        package com.example.sdk;
        import com.lokalapps.sdk.core.logging.Log;
        public class Sdk {
            public void run() { Log.INSTANCE.info("started"); new Log("sdk").level(Log.Level.INFO, 5L); }
        }
    """

    @Test fun `nothing is missing on the Core the SDK was built on`() {
        val core = compile("core", log)
        assertEquals(emptyList(), check(core, compile("sdk", sdk, classpath = listOf(core))))
    }

    @Test fun `a removed method, field and constructor are each reported with the class that uses them`() {
        val built = compile("core", log)
        val app = compile("app-core", "Log" to """
            package com.lokalapps.sdk.core.logging;
            public class Log {
                public Log() {}
                public int level(Level level, long since) { return 0; }
                public enum Level { DEBUG, INFO }
            }
        """)
        val missing = check(app, compile("sdk", sdk, classpath = listOf(built)))
        assertEquals(
            listOf(
                "com.lokalapps.sdk.core.logging.Log(String)",
                "com.lokalapps.sdk.core.logging.Log.INSTANCE: Log",
                "com.lokalapps.sdk.core.logging.Log.info(String)",
            ),
            missing.map { it.declaration },
        )
        assertTrue(missing.all { it.library == "com.example.sdk:sdk:1.0" && it.usedIn == listOf("com.example.sdk.Sdk") })
    }

    @Test fun `a method whose parameters or return type changed is reported as the one the SDK calls`() {
        val built = compile("core", log)
        val app = compile("app-core", "Log" to """
            package com.lokalapps.sdk.core.logging;
            public class Log {
                public static final Log INSTANCE = new Log();
                public Log() {}
                public Log(String tag) {}
                public void info(String message) {}
                public long level(Level level, long since) { return 0; }
                public enum Level { DEBUG, INFO }
            }
        """)
        assertEquals(
            listOf("com.lokalapps.sdk.core.logging.Log.level(Log.Level, long): int"),
            check(app, compile("sdk", sdk, classpath = listOf(built))).map { it.declaration },
        )
    }

    @Test fun `a removed class is reported once, not once for each of its members`() {
        val built = compile("core", log)
        val app = compile("app-core", "Other" to "package com.lokalapps.sdk.core.logging; public class Other {}")
        assertEquals(
            listOf("com.lokalapps.sdk.core.logging.Log", "com.lokalapps.sdk.core.logging.Log.Level"),
            check(app, compile("sdk", sdk, classpath = listOf(built))).map { it.declaration },
        )
    }

    @Test fun `a member the class inherits is found, from Core, from the JDK, or assumed on a class the app doesn't ship`() {
        val platform = compile("platform", "Service" to "package android.app; public class Service { public void stop() {} }")
        val core = compile("core", "Base" to """
            package com.lokalapps.sdk.core.app;
            public class Base extends android.app.Service implements Named { public void base() {} }
        """, "Named" to """
            package com.lokalapps.sdk.core.app;
            public interface Named { default String named() { return ""; } }
        """, "Child" to """
            package com.lokalapps.sdk.core.app;
            public class Child extends Base {}
        """, "Kind" to "package com.lokalapps.sdk.core.app; public enum Kind { ONE }", classpath = listOf(platform))
        val user = compile("sdk", "Sdk" to """
            package com.example.sdk;
            import com.lokalapps.sdk.core.app.*;
            public class Sdk {
                public String run(Child child) {
                    child.base(); child.named(); child.stop(); child.hashCode();
                    return Kind.ONE.name() + Kind.values().length + child.toString();
                }
            }
        """, classpath = listOf(core, platform))
        // The platform's classes aren't handed to the check, as Android's own aren't on an app's classpath.
        assertEquals(emptyList(), check(core, user))
    }

    @Test fun `an inherited member that is gone from every supertype is reported`() {
        val built = compile("core", "Base" to "package com.lokalapps.sdk.core.app; public class Base { public void base() {} }",
            "Child" to "package com.lokalapps.sdk.core.app; public class Child extends Base {}")
        val app = compile("app-core", "Base" to "package com.lokalapps.sdk.core.app; public class Base {}",
            "Child" to "package com.lokalapps.sdk.core.app; public class Child extends Base {}")
        val user = compile("sdk", "Sdk" to """
            package com.example.sdk;
            public class Sdk { public void run(com.lokalapps.sdk.core.app.Child child) { child.base(); } }
        """, classpath = listOf(built))
        assertEquals(listOf("com.lokalapps.sdk.core.app.Child.base()"), check(app, user).map { it.declaration })
    }

    @Test fun `a Core type the SDK extends, implements or only names in a signature is checked`() {
        val built = compile("core", log, "Base" to "package com.lokalapps.sdk.core.app; public class Base {}",
            "Handle" to "package com.lokalapps.sdk.core.app; public class Handle {}")
        val app = compile("app-core", "Other" to "package com.lokalapps.sdk.core.app; public class Other {}")
        val user = compile("sdk", "Sdk" to """
            package com.example.sdk;
            import com.lokalapps.sdk.core.app.*;
            import com.lokalapps.sdk.core.logging.Log;
            public abstract class Sdk extends Base implements Log.Listener { public abstract Handle[] handles(); }
        """, classpath = listOf(built))
        assertEquals(
            // Log itself is named too: a class file lists the class each nested class it uses sits in.
            listOf("com.lokalapps.sdk.core.app.Base", "com.lokalapps.sdk.core.app.Handle", "com.lokalapps.sdk.core.logging.Log", "com.lokalapps.sdk.core.logging.Log.Listener"),
            check(app, user).map { it.declaration },
        )
    }

    @Test fun `a use inside a lambda or a nested class is reported under the class it's written in`() {
        val built = compile("core", log)
        val app = compile("app-core", "Log" to "package com.lokalapps.sdk.core.logging; public class Log { public Log() {} }")
        val user = compile("sdk", "Sdk" to """
            package com.example.sdk;
            import com.lokalapps.sdk.core.logging.Log;
            public class Sdk {
                Runnable later = () -> new Log().info("later");
                class Inner { void run() { new Log().info("inner"); } }
            }
        """, classpath = listOf(built))
        val missing = check(app, user).single()
        assertEquals("com.lokalapps.sdk.core.logging.Log.info(String)", missing.declaration)
        assertEquals(listOf("com.example.sdk.Sdk"), missing.usedIn)
    }

    @Test fun `Core's own classes aren't checked against each other, and a jar is read like a class folder`() {
        val built = compile("core", log)
        val app = compile("app-core", "Log" to "package com.lokalapps.sdk.core.logging; public class Log { public Log() {} }",
            "Uses" to "package com.lokalapps.sdk.core.logging; public class Uses { Object log = new Log(); }")
        val user = jar(compile("sdk", sdk, classpath = listOf(built)))
        val appJar = jar(app)
        assertEquals(emptyList(), missingCoreApi(listOf(appJar), listOf(Library("com.lokalapps.sdk.core:core-logging:1.0", appJar))))
        assertEquals(5, missingCoreApi(listOf(appJar, user), listOf(Library("com.example.sdk:sdk:1.0", user))).size)
    }

    @Test fun `the message groups what's missing by library and names the app's Core`() {
        val message = missingCoreApiMessage("0.1.0-alpha.4", listOf(
            MissingCoreApi("com.example.sdk:sdk:1.0", "com.lokalapps.sdk.core.logging.Log.info(String)", listOf("com.example.sdk.Sdk", "com.example.sdk.Other")),
            MissingCoreApi("com.example.sdk:sdk:1.0", "com.lokalapps.sdk.core.logging.Log.Level", listOf("com.example.sdk.Sdk")),
        ))
        assertEquals(
            """
            Lokal SDKs in this app use Lokal Core API that the app's Core, 0.1.0-alpha.4, doesn't have:
            - com.example.sdk:sdk:1.0 uses
                com.lokalapps.sdk.core.logging.Log.info(String)   (in com.example.sdk.Sdk and 1 more)
                com.lokalapps.sdk.core.logging.Log.Level   (in com.example.sdk.Sdk)
            The app would crash when it reaches that code. Use a Lokal Core that has these for the app's Lokal Core plugins, or SDK releases built for Core 0.1.0-alpha.4.
            """.trimIndent(),
            message,
        )
    }

    private fun check(core: File, sdk: File) = missingCoreApi(listOf(core, sdk), listOf(Library("com.example.sdk:sdk:1.0", sdk)))

    /** Compiles Java [sources], each a class name and its text, into a new class folder. */
    private fun compile(name: String, vararg sources: Pair<String, String>, classpath: List<File> = emptyList()): File {
        val sourceDirectory = File(root, "$name-src").apply { mkdirs() }
        val output = File(root, name).apply { mkdirs() }
        val files = sources.map { (type, text) -> File(sourceDirectory, "$type.java").apply { writeText(text.trimIndent()) } }
        val compiler = ToolProvider.getSystemJavaCompiler()
        val arguments = listOf("-d", output.path, "-cp", classpath.joinToString(File.pathSeparator) { it.path }, "-nowarn") + files.map { it.path }
        val errors = java.io.ByteArrayOutputStream()
        assertEquals(0, compiler.run(null, null, errors, *arguments.toTypedArray()), errors.toString())
        return output
    }

    private fun jar(classes: File): File = File(root, "${classes.name}.jar").also { jar ->
        ZipOutputStream(jar.outputStream()).use { zip ->
            classes.walkTopDown().filter { it.isFile }.forEach { file ->
                zip.putNextEntry(ZipEntry(file.relativeTo(classes).invariantSeparatorsPath))
                zip.write(file.readBytes())
                zip.closeEntry()
            }
        }
    }
}
