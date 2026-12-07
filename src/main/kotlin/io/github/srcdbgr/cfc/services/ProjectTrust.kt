package io.github.srcdbgr.cfc.services

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project

/**
 * Whether the plugin may have programs run that a project names. It never runs one itself; but
 * for the changed files cfc starts git, and git runs the filters the repository configures
 * (`filter.<name>.clean` and `.process`, as every `git status` in that repository does). That is
 * for projects the user has said to trust, and for no other: a project in the IDE's safe mode
 * gets no run that asks git.
 */
object ProjectTrust {
    fun allowsGit(project: Project): Boolean = TrustedProjects.isProjectTrusted(project)
}
