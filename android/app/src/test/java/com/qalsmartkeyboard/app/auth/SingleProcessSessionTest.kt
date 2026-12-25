package com.qalsmartkeyboard.app.auth

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Refreshes are single-flight because the companion app and the keyboard (IME) run in one process and share one
 * `SessionManager` (`AuthGraph`), whose lock serialises every refresh of the device (ADR 0035, ADR 0007 D8). A component
 * moved to another process (`android:process`) would get its own `SessionManager` over the same token file. Two
 * processes refreshing with the same refresh token, or one keeping a copy the other already rotated, is refresh-token
 * reuse: the server revokes the whole family. This source-level guard fails before that can ship. Such a move needs a
 * lock across processes first.
 */
class SingleProcessSessionTest {
    private fun androidRoot(): File {
        // Gradle runs unit tests with the module directory as the working directory.
        val here = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(here) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
    }

    @Test fun noManifestDeclaresASecondProcess() {
        val manifests = androidRoot().listFiles().orEmpty()
            .flatMap { module -> File(module, "src").listFiles().orEmpty().map { File(it, "AndroidManifest.xml") } }
            .filter { it.isFile }
        assertTrue("manifests found: $manifests", manifests.any { it.path.replace('\\', '/').endsWith("app/src/main/AndroidManifest.xml") })
        assertTrue("manifests found: $manifests", manifests.any { it.path.replace('\\', '/').endsWith("ime/src/main/AndroidManifest.xml") })
        val hits = manifests.filter { it.readText().contains("android:process") }
        assertTrue("android:process in $hits", hits.isEmpty())
    }
}
