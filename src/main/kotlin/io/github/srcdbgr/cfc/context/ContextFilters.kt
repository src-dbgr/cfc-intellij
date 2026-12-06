package io.github.srcdbgr.cfc.context

import io.github.srcdbgr.cfc.client.model.CfcFormat

/**
 * What the user chose a document to be made of, apart from where it is taken from: the filters and
 * the layout. The tool window edits and remembers one of these per project; the actions of the
 * Project view use the defaults of the settings.
 */
data class ContextFilters(
    val format: CfcFormat = CfcFormat.PLAIN,
    val extensions: List<String> = emptyList(),
    val includePatterns: List<String> = emptyList(),
    val ignorePatterns: List<String> = emptyList(),
    val nameContains: String = "",
    val contentContains: String = "",
    val caseSensitive: Boolean = false,
    val respectGitignore: Boolean = true,
    /** `null`: the default of cfc. */
    val maxFileSizeBytes: Long? = null,
    val includeTree: Boolean = true,
    val includeHeader: Boolean = true,
)
