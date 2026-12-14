package io.healthassistant.android

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Notification and UI copy must come from resources, never from a Kotlin
 * literal.
 *
 * Found on 2026-12-14: `PullSyncWorker` posted "New examination results" and an
 * English-pluralised "$n new result(s) available" as literals, so a German or
 * Chinese app showed an English notification. Lint does not catch it (the
 * literal is an argument, not a resource mismatch), so this scan does.
 */
class NotificationCopyGuardTest {
    private val literalCopy =
        listOf(
            Regex("""\b(?:setContentTitle|setContentText|setTicker)\s*\(\s*"[^"]*[A-Za-z][^"]*""""),
            Regex("""\b(?:title|text|body|message)\s*=\s*"[^"]*[A-Za-z][^"]*""""),
            Regex("""\b(?:showSnackbar|Toast\.makeText)\s*\([^)]*"[^"]*[A-Za-z][^"]*""""),
        )

    /** Literal arguments that are not user copy (log tags, keys, route names). */
    private val allowed =
        mapOf(
            "Skeleton.kt" to "Compose animation labels",
            "AnimatedValueText.kt" to "Compose animation labels",
        )

    @Test
    fun notification_and_ui_copy_never_uses_a_kotlin_literal() {
        val root = sourceDir("src/main/java/io/healthassistant/android")
        val files =
            listOf(File(root, "work"), File(root, "notifications"))
                .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        assertTrue("expected notification sources under ${root.path}", files.isNotEmpty())

        val violations =
            files.flatMap { file ->
                if (file.name in allowed) return@flatMap emptyList()
                val code = stripComments(file.readText())
                literalCopy.mapNotNull { pattern -> pattern.find(code) }.map { match ->
                    val line = code.substring(0, match.range.first).count { it == '\n' } + 1
                    "${file.relativeTo(root).path}:$line ${match.value.trim().take(60)}"
                }
            }

        assertTrue(
            "Notification/UI copy must be a string resource (a literal cannot be " +
                "translated). Violations: ${violations.joinToString()}. " +
                "Allowlisted files: ${allowed.entries.joinToString { "\"${it.key}\" — ${it.value}" }}",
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
