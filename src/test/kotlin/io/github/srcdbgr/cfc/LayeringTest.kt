package io.github.srcdbgr.cfc

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readLines

/**
 * The layers of `docs/architecture.md`, kept by a test: every package of the plugin has a rank, and
 * a file may import from its own package and from packages of a lower rank only. So there is no
 * cycle between packages, and none can come in unnoticed.
 */
class LayeringTest {
    private val root = "io.github.srcdbgr.cfc"

    /** From the bottom up. Packages of one rank do not know each other. */
    private val layers: List<Set<String>> = listOf(
        setOf(""), // the message bundle, the icons, the identifiers of plugin.xml
        setOf("client.model"),
        setOf("client.args", "client.json"),
        setOf("client.process"),
        setOf("client.exec"),
        setOf("client.binary"),
        setOf("client"),
        setOf("context"),
        setOf("settings"),
        setOf("presentation"),
        setOf("notification"),
        setOf("services"),
        setOf("ui"),
        setOf("settings.ui", "toolwindow", "actions"),
    )

    private val rank: Map<String, Int> = layers.flatMapIndexed { index, packages -> packages.map { it to index } }.toMap()

    private val sources = Path.of(System.getProperty("user.dir"), "src/main/kotlin")

    private fun packageOf(qualifiedName: String): String =
        rank.keys.filter { it.isNotEmpty() && (qualifiedName == "$root.$it" || qualifiedName.startsWith("$root.$it.")) }
            .maxByOrNull { it.length }.orEmpty()

    @Test
    fun `a package imports from lower layers only`() {
        val violations = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        Files.walk(sources).use { files ->
            files.filter { it.extension == "kt" }.forEach { file ->
                val lines = file.readLines()
                val declared = lines.first { it.startsWith("package ") }.removePrefix("package ").trim()
                val own = declared.removePrefix(root).removePrefix(".")
                seen += own
                val ownRank = rank[own]
                if (ownRank == null) {
                    violations += "$file: the package '$own' has no layer"
                    return@forEach
                }
                lines.filter { it.startsWith("import $root.") }.forEach { line ->
                    val imported = packageOf(line.removePrefix("import ").substringBefore(" as ").trim().substringBeforeLast('.'))
                    if (imported != own && rank.getValue(imported) >= ownRank) {
                        violations += "${sources.relativize(file)}: '$own' imports from '$imported'"
                    }
                }
            }
        }

        assertEquals("imports against the layering", emptyList<String>(), violations)
        assertEquals("layers without a package", emptySet<String>(), rank.keys - seen)
    }
}
