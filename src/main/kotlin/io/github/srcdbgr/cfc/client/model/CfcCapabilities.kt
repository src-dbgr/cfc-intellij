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

    /**
     * cfc applies the ignore files of a repository whatever its root is: also those of the
     * directories above the root, up to the root of the repository. Without it cfc reads ignore
     * files from its root downwards only, and has to be run from the root of the repository for
     * them to apply.
     */
    val ignoreFilesAbove: Boolean get() = IGNORE_FILES_ABOVE in features

    /**
     * `--changed`, with `--since` and `--diff`: a run of the files git tells as changed, which says
     * what became of each (`change`). Without it there is no such run.
     */
    val changed: Boolean get() = CHANGED in features

    /**
     * `--token-budget`: a document of the files that fit into a number of tokens; what does not fit
     * is reported as `over_budget`. Without it a document holds every file that is selected.
     */
    val tokenBudget: Boolean get() = TOKEN_BUDGET in features

    /**
     * A run can be told to keep to its project: a symbolic link that leads out of the root is not
     * read, nor is what is no regular file. Without it cfc reads a link to a file wherever it leads:
     * such a cfc is not run on a project that is not trusted.
     */
    val keepToProject: Boolean get() = KEEP_TO_PROJECT in features

    companion object {
        /** `--files-from`, `--progress` and `--include-document`: what every invocation of the client relies on. */
        val REQUIRED: Set<String> = setOf("files_from", "progress", "include_document")

        // The abilities that came after cfc 0.6.0, as docs/cli.md of cfc names them.
        const val DIRECTORIES_IN_FILES: String = "directories_in_files"
        const val TREE_SELECTION: String = "tree_selection"
        const val IGNORE_FILES_ABOVE: String = "ignore_files_above"

        // The abilities of cfc 0.8.0.
        const val CHANGED: String = "changed"
        const val TOKEN_BUDGET: String = "token_budget"

        // The ability of cfc 0.9.0.
        const val KEEP_TO_PROJECT: String = "keep_to_project"

        /** The version of cfc that first keeps a run to its project: the one place that knows it, for a message that names it. */
        const val KEEP_TO_PROJECT_VERSION: String = "0.9.0"
    }
}
