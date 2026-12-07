package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.Messages
import io.github.srcdbgr.cfc.CfcBundle

/** Asks from which revision the changes are to be told. To be called on the UI thread. */
object RevisionPrompt {
    /**
     * @param suggestion what the field holds when the dialog opens: the branch the work is usually compared with
     * @return the revision as it was typed, without the blanks around it; `null` if the user changed their mind
     */
    fun ask(project: Project, suggestion: String): String? =
        Messages.showInputDialog(
            project,
            CfcBundle.message("changes.since.label"),
            CfcBundle.message("changes.since.title"),
            null,
            suggestion,
            RevisionValidator,
        )?.trim()
}

/**
 * What can be a revision at all: some text that does not begin with `-` (cfc refuses that, so
 * that a revision is never read as an option of git). Whether it names a commit, git says when
 * the run is made.
 */
object RevisionValidator : InputValidatorEx {
    override fun getErrorText(inputString: String): String? =
        if (inputString.isBlank() || inputString.trim().startsWith("-")) CfcBundle.message("changes.since.invalid") else null

    override fun checkInput(inputString: String): Boolean = getErrorText(inputString) == null

    override fun canClose(inputString: String): Boolean = checkInput(inputString)
}
