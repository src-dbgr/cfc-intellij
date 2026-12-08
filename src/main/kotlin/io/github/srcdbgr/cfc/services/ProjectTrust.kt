package io.github.srcdbgr.cfc.services

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project

/**
 * Whether the plugin may have programs run that a project names. It never runs one itself; but
 * for the changed files cfc starts git, and git runs the filters the repository configures
 * (`filter.<name>.clean` and `.process`, as every `git status` in that repository does). That is
 * for projects the user has said to trust, and for no other: a project in the IDE's safe mode
 * gets no run that asks git.
 *
 * It does read what a project names: a symbolic link, wherever it leads. See [isTrusted].
 */
object ProjectTrust {
    fun allowsGit(project: Project): Boolean = isTrusted(project)

    /**
     * Whether the user has said to trust the project. The files of one they have not may be
     * anything: a link in it may lead to a file of theirs outside of it, which a document of the
     * project would then hold. So a run in such a project keeps to the project, where the cfc in
     * use can be told to (`CfcCapabilities.keepToProject`).
     */
    fun isTrusted(project: Project): Boolean = TrustedProjects.isProjectTrusted(project)
}
