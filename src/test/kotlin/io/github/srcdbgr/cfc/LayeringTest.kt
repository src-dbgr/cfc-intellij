package io.github.srcdbgr.cfc

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readLines

/**
 * The layers of `docs/architecture.md`, kept by a test: every package of the plugin has a rank, and
 * a file may refer to its own package and to packages of a lower rank only. So there is no cycle
 * between packages, and none can come in unnoticed.
 *
 * A reference is an import or a qualified name in the code. The test reads the sources as text,
 * so what it cannot see is a reference that names no package: a class of another package that is
 * reached without naming it (through a type alias, or by reflection over a string).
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

    /** The source without its comments and string literals: what is left is code. (A rough cut, which is enough for names.) */
    private fun code(file: Path): String = file.readLines().joinToString("\n")
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("//.*"), "")
        .replace(Regex("\"(?:[^\"\\\\\n]|\\\\.)*\""), "\"\"")

    /**
     * The packages of the plugin a file refers to: by an import, or by a qualified name anywhere
     * in its code (`io.github.srcdbgr.cfc.ui.SaveTargetChooser.choose(...)` needs no import).
     */
    private fun referencedPackages(file: Path): Set<String> =
        Regex(Regex.escape(root) + "(?:\\.[a-z][A-Za-z0-9_]*)*").findAll(code(file))
            .map { packageOf(it.value) }
            .toSet()

    @Test
    fun `a package refers to lower layers only`() {
        val violations = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        Files.walk(sources).use { files ->
            files.filter { it.extension == "kt" }.forEach { file ->
                val declared = file.readLines().first { it.startsWith("package ") }.removePrefix("package ").trim()
                val own = declared.removePrefix(root).removePrefix(".")
                seen += own
                val ownRank = rank[own]
                if (ownRank == null) {
                    violations += "$file: the package '$own' has no layer"
                    return@forEach
                }
                referencedPackages(file).filter { it != own && rank.getValue(it) >= ownRank }.forEach { referenced ->
                    violations += "${sources.relativize(file)}: '$own' refers to '$referenced'"
                }
            }
        }

        assertEquals("references against the layering", emptyList<String>(), violations)
        assertEquals("layers without a package", emptySet<String>(), rank.keys - seen)
    }

    /**
     * The client and the use cases know no IDE: they are plain Kotlin over a process. The one
     * exception is the package that runs the process, which does so with the process API of the
     * platform.
     */
    @Test
    fun `the client and the use cases do not refer to the IDE`() {
        val free = rank.keys.filter { (it.startsWith("client") && it != "client.process") || it == "context" }
        val violations = mutableListOf<String>()
        Files.walk(sources).use { files ->
            files.filter { it.extension == "kt" }.forEach { file ->
                val own = file.readLines().first { it.startsWith("package ") }.removePrefix("package ").trim().removePrefix(root).removePrefix(".")
                if (own in free && Regex("\\bcom\\.intellij\\.").containsMatchIn(code(file))) violations += "${sources.relativize(file)} refers to com.intellij"
            }
        }

        assertEquals(emptyList<String>(), violations)
    }
}
