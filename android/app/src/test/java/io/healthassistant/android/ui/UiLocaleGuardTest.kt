package io.healthassistant.android.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the per-app locale contract: UI code must resolve its locale from the
 * composition/resources via `appLocale()`, never from the JVM default, which
 * stays the system locale after an AppCompat per-app switch on API < 33.
 */
class UiLocaleGuardTest {
    private val allowed: Map<String, String> = emptyMap()

    @Test
    fun no_ui_source_reads_the_jvm_default_locale() {
        val dir = sourceDir("src/main/java/io/healthassistant/android/ui")
        val files = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("expected Kotlin UI sources under ${dir.path}", files.isNotEmpty())
        allowed.values.forEach { reason -> assertTrue("allowlist entries must state why", reason.isNotBlank()) }

        val violations =
            files.flatMap { file ->
                val relative = file.relativeTo(dir).path
                if (relative in allowed) {
                    emptyList()
                } else {
                    val code = stripComments(file.readText())
                    Regex("""\bLocale\.getDefault\s*\(""")
                        .findAll(code)
                        .map { match ->
                            val line = code.substring(0, match.range.first).count { it == '\n' } + 1
                            "$relative:$line"
                        }.toList()
                }
            }
        val allowlist = allowed.entries.joinToString { "\"${it.key}\" — ${it.value}" }
        assertTrue(
            "Use appLocale() instead of Locale.getDefault() in UI code. " +
                "Violations: ${violations.joinToString()}. Allowed exceptions: $allowlist",
            violations.isEmpty(),
        )
    }

    private fun stripComments(source: String): String =
        source
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lineSequence()
            .joinToString("\n") { line -> line.substringBefore("//") }

    private fun sourceDir(path: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        return File(path)
    }
}
