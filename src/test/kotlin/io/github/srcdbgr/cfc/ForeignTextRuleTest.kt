package io.github.srcdbgr.cfc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.extension
import kotlin.io.path.readText

/**
 * "Somebody else's text is text" of `docs/architecture.md`, kept by a test: each of its rules has
 * one place, and a component that is added shows its text by them or does not pass.
 *
 * The test reads the sources as text, as `LayeringTest` does. What it cannot see is a text that
 * is set later (`label.text = …`) on a component that somebody else made and nobody told
 * `plainText()`, and a text handed to the IDE by a call it does not know (a dialog, the title of
 * a section): whoever adds one adds its test to `ForeignTextInComponentsTest`.
 */
class ForeignTextRuleTest {
    /**
     * A source in two readings of the same length, so that a place in one is the same place in the other.
     *
     * @property code the source with its comments blanked
     * @property bare the same with what its string and character literals hold blanked as well: names and brackets only
     */
    private class Source(text: String) {
        val code: String
        val bare: String

        init {
            val code = StringBuilder(text)
            val bare = StringBuilder(text)
            fun StringBuilder.blank(from: Int, to: Int) = (from until minOf(to, length)).forEach { if (this[it] != '\n') this[it] = ' ' }
            var at = 0
            while (at < text.length) {
                val end = when {
                    text.startsWith("//", at) -> text.indexOf('\n', at).orEnd(text).also { code.blank(at, it) }
                    text.startsWith("/*", at) -> blockCommentEnd(text, at).also { code.blank(at, it) }
                    text.startsWith("\"\"\"", at) -> (text.indexOf("\"\"\"", at + 3).orEnd(text)).also { bare.blank(at + 3, it) } + 3
                    text[at] == '"' -> stringEnd(text, at).also { bare.blank(at + 1, it) } + 1
                    text[at] == '\'' -> (if (text.getOrNull(at + 1) == '\\') text.indexOf('\'', at + 3).orEnd(text) else at + 2).also { bare.blank(at + 1, it) } + 1
                    else -> at + 1
                }
                if (text.startsWith("//", at) || text.startsWith("/*", at)) bare.blank(at, end)
                at = end
            }
            this.code = code.toString()
            this.bare = bare.toString()
        }

        private fun Int.orEnd(text: String): Int = if (this < 0) text.length else this

        /** Behind the comment that begins at [from]. A comment of Kotlin may hold another. */
        private fun blockCommentEnd(text: String, from: Int): Int {
            var depth = 0
            var at = from
            while (at < text.length) {
                when {
                    text.startsWith("/*", at) -> { depth++; at += 2 }
                    text.startsWith("*/", at) -> { depth--; at += 2; if (depth == 0) return at }
                    else -> at++
                }
            }
            return text.length
        }

        /** The quote that ends the string that begins at [from] (or the end of its line: a string does not go on behind it). */
        private fun stringEnd(text: String, from: Int): Int {
            var at = from + 1
            while (at < text.length && text[at] != '"' && text[at] != '\n') at += if (text[at] == '\\') 2 else 1
            return minOf(at, text.length)
        }

        /** The bracket that closes the one at [open]. */
        fun close(open: Int): Int {
            var depth = 0
            for (at in open until bare.length) {
                when (bare[at]) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> if (--depth == 0) return at
                }
            }
            return bare.length
        }

        /** What is between the brackets of the call whose bracket opens at [open], argument by argument, as it is written. */
        fun arguments(open: Int): List<Expression> {
            val close = close(open)
            val starts = mutableListOf(open + 1)
            var depth = 0
            for (at in open + 1 until close) {
                when (bare[at]) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                    ',' -> if (depth == 0) starts += at + 1
                }
            }
            return starts.zip(starts.drop(1).map { it - 1 } + close).map { (from, to) -> expression(from, to) }.filter { it.text.isNotEmpty() }
        }

        /** What is written from [from] to [to], without the blanks around it. */
        fun expression(from: Int, to: Int): Expression {
            val text = code.substring(from, to)
            val start = from + text.length - text.trimStart().length
            return Expression(this, start, text.trim())
        }

        fun line(at: Int): String = code.substring(code.lastIndexOf('\n', at) + 1, code.indexOf('\n', at).orEnd(code)).trim()
    }

    /** Something that is written in a source, from [start] on. */
    private class Expression(private val source: Source, private val start: Int, val text: String) {
        /** A text of the bundle as it is: nothing is filled in. */
        val isOwn: Boolean get() = OWN.matches(text)

        /**
         * A text of the bundle, as it is or with nothing filled in but what `Presentation` words
         * by one of [by] (`Presentation.html(…)`).
         */
        fun isOwnFilledBy(by: List<String>): Boolean {
            if (isOwn) return true
            if (!isCallOf(MESSAGE)) return false
            val arguments = source.arguments(start + MESSAGE.length - 1)
            return KEY.matches(arguments.first().text) && arguments.drop(1).all { argument -> by.any { argument.isCallOf("Presentation.$it(") } }
        }

        /** Whether it is one call of [function] (written with its bracket) and nothing else: the bracket that closes the call ends it. */
        private fun isCallOf(function: String): Boolean = text.startsWith(function) && source.close(start + function.length - 1) == start + text.length - 1

        private companion object {
            const val MESSAGE = "CfcBundle.message("
            val KEY = Regex("\"[A-Za-z0-9.]+\"")
            val OWN = Regex("CfcBundle\\.message\\(\"[A-Za-z0-9.]+\"\\)")
        }
    }

    /** The sources, each by its path from the root of the sources, with `/` between its names on every system. */
    private val sources: Map<String, Source> = Path.of(System.getProperty("user.dir"), "src/main/kotlin").let { root ->
        Files.walk(root).use { files ->
            files.filter { it.extension == "kt" }.toList().associate { root.relativize(it).joinToString("/") to Source(it.readText()) }
        }
    }

    /** The one source that is [path], from one of its folders on (`ui/PlainText.kt`). */
    private fun the(path: String): String = sources.keys.single { it.endsWith("/$path") }

    private val plainText get() = the("ui/PlainText.kt")
    private val presentation get() = the("presentation/Presentation.kt")

    private fun filesWith(pattern: Regex, reading: (Source) -> String): Set<String> = sources.filterValues { pattern.containsMatchIn(reading(it)) }.keys

    /**
     * Every call of one of [names] in the sources that [within] holds for: what a violation is
     * said with, and its arguments. Where a function of such a name is declared (`fun comment(`,
     * `private fun <T> Row.comment(`) is no call.
     */
    private fun calls(names: List<String>, within: (Source) -> Boolean = { true }): List<Triple<String, String, List<Expression>>> =
        sources.filterValues(within).flatMap { (file, source) ->
            Regex("\\b(?:${names.joinToString("|")})\\(").findAll(source.bare)
                .filterNot { DECLARED.containsMatchIn(source.bare.substring(source.bare.lastIndexOf('\n', it.range.first) + 1, it.range.first)) }
                .map { Triple(file, "$file: ${source.line(it.range.first)}", source.arguments(it.range.last)) }
        }

    /** Whether a source builds a form with the UI DSL: only there `row(…)` or `comment(…)` is a call of it. */
    private fun usesDsl(source: Source): Boolean = "import com.intellij.ui.dsl.builder." in source.bare

    @Test
    fun `the reading of a source knows a comment from a string`() {
        assertEquals(listOf(true, true, true, false, false), listOf("fun ", "private fun <T> Row.", "    internal fun Cell<JBTextField>.", "    ", "val fun_ = x.").map(DECLARED::containsMatchIn))
        val source = Source("val a = \"http://x /* no comment\" // a comment \"<html>\"\n/* one /* in */ another \"<html>\" */ val b = '\"' + \"\"\"raw \" // text\"\"\" + f(\"a, b\", c)")

        assertEquals("val a = \"http://x /* no comment\"", source.code.lines().first().trim())
        assertEquals("val b = '\"' + \"\"\"raw \" // text\"\"\" + f(\"a, b\", c)", source.code.lines().last().trim())
        assertEquals("val b = ' ' + \"\"\"             \"\"\" + f(\"    \", c)", source.bare.lines().last().trim())
        assertEquals(listOf("\"a, b\"", "c"), source.arguments(source.bare.indexOf("f(") + 1).map { it.text })
        assertEquals(source.code.length, source.bare.length)
    }

    @Test
    fun `one place tells a component that its text is no HTML, and one place writes HTML around a text and escapes it`() {
        assertEquals(setOf(plainText), filesWith(Regex("html\\.disable|BasicHTML")) { it.code })
        assertEquals(setOf(presentation), filesWith(Regex("<html", RegexOption.IGNORE_CASE)) { it.code })
        assertEquals(setOf(presentation), filesWith(Regex("\\b(?:escapeXmlEntities|escapeXml|XmlStringUtil|wrapInHtml\\w*|HtmlBuilder|HtmlChunk)\\b")) { it.bare })
    }

    /**
     * A component that takes a text that begins with `<html>` for HTML (or is there for showing
     * HTML) is made in `ui/PlainText.kt`, which tells it not to, and nowhere else: not by its
     * constructor, not as the class another one extends, not by a factory of its own.
     */
    @Test
    fun `a component that can render HTML is made in one place`() {
        val made = Regex("\\b(?:${HTML_COMPONENTS.joinToString("|")})\\s*(?:<[^>\\n]*>)?\\s*(?:\\(|\\.\\s*[a-z])")
        val violations = sources.filterKeys { it != plainText }.flatMap { (file, source) ->
            made.findAll(source.bare).filterNot { source.line(it.range.first).startsWith("import ") }.map { "$file: ${source.line(it.range.first)}" }
        }

        assertEquals(emptyList<String>(), violations)
        assertTrue("the place makes them", made.containsMatchIn(sources.getValue(plainText).bare))
    }

    /** A tooltip is HTML for the IDE: it is a text of the bundle as it is, or it went through `Presentation.tooltip`. */
    @Test
    fun `a tooltip is a text of the plugin, or an escaped one`() {
        fun escaped(text: String) = text.startsWith("Presentation.tooltip(") || text.endsWith("?.let(Presentation::tooltip)")
        val assigned = sources.flatMap { (file, source) ->
            Regex("\\b[tT]ool[tT]ipText\\s*=(?!=)").findAll(source.bare).mapNotNull { match ->
                var end = source.code.indexOf('\n', match.range.last).let { if (it < 0) source.code.length else it }
                // To the end of the line, without the bracket that closes a block the line is all of.
                fun open(bracket: Char) = source.bare.substring(match.range.last + 1, end).count { it == bracket }
                while (source.bare.substring(match.range.last + 1, end).trimEnd().endsWith("}") && open('}') > open('{')) end = source.bare.lastIndexOf('}', end - 1)
                val value = source.expression(match.range.last + 1, end)
                "$file: ${source.line(match.range.first)}".takeUnless { value.isOwn || escaped(value.text) }
            }
        }
        val set = calls(listOf("setToolTipText", "setTooltipText")).filterNot { (_, _, arguments) -> arguments.size == 1 && (arguments[0].isOwn || escaped(arguments[0].text)) }.map { it.second }
        // A tooltip that is computed when it is asked for, or one of the IDE's own making, has no rule here: there is none.
        val other = sources.flatMap { (file, source) ->
            Regex("\\b(?:get[tT]ool[tT]ipText|createToolTip|HelpTooltip|IdeTooltip|GotItTooltip)\\b").findAll(source.bare)
                .filterNot { source.line(it.range.first).startsWith("import ") }.map { "$file: ${source.line(it.range.first)}" }
        }

        assertEquals(emptyList<String>(), assigned + set + other)
        assertTrue("there are such tooltips", sources.values.any { "toolTipText =" in it.bare })
    }

    /**
     * What the UI DSL makes a label, a button or a comment of, and the message of a validation
     * (which the IDE shows in a tooltip): a text of the bundle. Where the DSL reads its text as
     * HTML always (a comment, a text), what is filled in is escaped or a number; where it makes a
     * label or a button, nothing is filled in, or the component gets its text later and is told
     * `plainText()` there and then.
     */
    @Test
    fun `a text of the UI DSL and of a validation is a text of the plugin`() {
        val html = calls(listOf("comment", "text", "rowComment"), ::usesDsl).filterNot { (_, _, arguments) ->
            arguments.isEmpty() || arguments[0].isOwnFilledBy(listOf("html", "size", "count", "tokens"))
        }
        val labels = (calls(listOf("label", "row", "group", "collapsibleGroup", "buttonsGroup", "panel", "link", "browserLink"), ::usesDsl) + calls(listOf("ValidationInfo"))).filterNot { (_, _, arguments) ->
            arguments.isEmpty() || arguments[0].isOwn
        }
        val buttons = calls(listOf("radioButton", "checkBox", "button", "threeStateCheckBox", "segmentedButton", "dropDownLink", "actionButton"), ::usesDsl).filterNot { (_, line, arguments) ->
            arguments.isEmpty() || arguments[0].isOwn || (arguments[0].text == "\"\"" && ".plainText()" in line)
        }

        assertEquals(emptyList<String>(), (html + labels + buttons).map { it.second })
        listOf("comment", "row", "radioButton", "checkBox").forEach { assertTrue("there are calls of $it", calls(listOf(it), ::usesDsl).isNotEmpty()) }
        assertTrue("there are validations", calls(listOf("ValidationInfo")).isNotEmpty())
    }

    /** What a cfc said of itself when it was tested is worded where every such text is: the settings page does not fill in a text of its own. */
    @Test
    fun `the result of Test is worded in Presentation`() {
        assertEquals(setOf(presentation), filesWith(Regex("settings\\.binary\\.test\\.ok")) { it.code })
    }

    /**
     * The progress of a run is shown by the IDE, in components that are not the plugin's to tell
     * anything. A text is taken for HTML by how it begins, so a text of the progress begins with
     * words of the plugin, never with what is filled in (the name of a file).
     */
    @Test
    fun `a text of the progress begins with words of the plugin`() {
        val texts = Properties().apply {
            Files.newBufferedReader(Path.of(System.getProperty("user.dir"), "src/main/resources/messages/CfcBundle.properties")).use(::load)
        }
        val progress = texts.stringPropertyNames().filter { it.startsWith("progress.") }.associateWith(texts::getProperty)

        assertEquals(emptyMap<String, String>(), progress.filterValues { it.firstOrNull()?.isLetter() != true })
        assertTrue("there are such texts", progress.isNotEmpty())
    }

    private companion object {
        /** What a line holds before the name of a function where the function is declared, with or without a receiver. */
        val DECLARED = Regex("\\bfun\\s+(?:<[^>]*>\\s*)?(?:[\\w<>?, ]+\\.)?$")

        /** The components of Swing and of the IDE that render a text as HTML if it begins so, or always. */
        val HTML_COMPONENTS = listOf(
            "JLabel", "JBLabel", "JButton", "JToggleButton", "JRadioButton", "JBRadioButton", "JCheckBox", "JBCheckBox",
            "JMenuItem", "JBMenuItem", "JCheckBoxMenuItem", "JRadioButtonMenuItem", "JMenu", "JToolTip",
            "ActionLink", "LinkLabel", "HyperlinkLabel", "JEditorPane", "JTextPane", "JBHtmlPane", "HtmlPanel",
            "SimpleListCellRenderer", "DefaultTableCellRenderer", "DefaultListCellRenderer", "DefaultTreeCellRenderer",
        )
    }
}
