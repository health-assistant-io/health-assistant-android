package io.healthassistant.shared.bridge

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The documented convention — every bridge client is built through
 * [BridgeClients] so throttling, coalescing and the transport policy apply —
 * is enforced here: no production source outside `BridgeTransport.kt` may
 * construct a [io.healthassistant.bridge.BridgeClient] or an
 * `io.ktor.client.HttpClient` directly.
 */
class ClientConstructionArchitectureTest {
    private val directClient = Regex("""\bBridgeClient\s*\(""")
    private val directHttpClient = Regex("""\bHttpClient\s*\(""")

    @Test
    fun `production code constructs clients only inside BridgeClients`() {
        val root = repoRoot()
        val sources =
            listOf(
                File(root, "shared/src/jvmMain"),
                File(root, "shared/src/commonMain"),
                File(root, "android/app/src/main"),
            ).flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
                .filterNot { it.name == "BridgeTransport.kt" }

        val violations =
            sources.mapNotNull { file ->
                val text = file.readText()
                val match = directClient.find(text) ?: directHttpClient.find(text) ?: return@mapNotNull null
                val line = text.take(match.range.first).count { it == '\n' } + 1
                "${file.relativeTo(root)}:$line ${match.value.trim()}"
            }

        assertTrue(
            "construct bridge clients only through BridgeClients:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "android/app/src/main").isDirectory) return dir
            dir = dir.parentFile
        }
        error("could not locate the app repository root from ${System.getProperty("user.dir")}")
    }
}
