package io.github.srcdbgr.cfc.client.model

/**
 * What a cfc can do beyond the first version of its interface, as the `features` of
 * `cfc version --json` name it. This is the one place that knows the names; the rest of the plugin
 * asks for an ability and falls back where a cfc lacks it.
 */
data class CfcCapabilities(val features: Set<String>) {
    /** What the plugin cannot do without: a cfc that lacks one of these is refused. */
    val missingRequired: Set<String> get() = REQUIRED - features

    /**
     * `--files-from` takes directories: a named directory stands for the files the scan lists
     * below it, and one the scan does not list (it is ignored) is reported with the skip reason
     * `ignored`. Without it the plugin resolves a selected directory to its files with a plan.
     */
    val directoriesInFiles: Boolean get() = DIRECTORIES_IN_FILES in features

    /**
     * `--tree selection`: the directory tree of the document shows the files of the document and
     * the directories that lead to them, instead of the whole root. Without it a document of a
     * selection gets no tree.
     */
    val treeSelection: Boolean get() = TREE_SELECTION in features

    companion object {
        /** `--files-from`, `--progress` and `--include-document`: what every invocation of the client relies on. */
        val REQUIRED: Set<String> = setOf("files_from", "progress", "include_document")

        // The abilities that came after cfc 0.6.0, as docs/cli.md of cfc names them.
        const val DIRECTORIES_IN_FILES: String = "directories_in_files"
        const val TREE_SELECTION: String = "tree_selection"
    }
}
