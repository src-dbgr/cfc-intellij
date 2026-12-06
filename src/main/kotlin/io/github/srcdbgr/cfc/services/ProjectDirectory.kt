package io.github.srcdbgr.cfc.services

import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * The directory of a project: the one notion of it in the plugin. It is what a relative path of
 * the tool window is relative to, and the root of a run outside of any repository.
 */
object ProjectDirectory {
    /** `null` for a project without a directory on the disk of this machine. */
    fun of(project: Project): Path? = project.guessProjectDir()?.let(LocalFiles::pathOf)

    /**
     * The directory a text of the tool window names: the directory of the project if it is empty,
     * and relative to it if it is relative.
     *
     * @return `null` if the text is no path, or needs a project directory and there is none
     */
    fun resolve(project: Project, text: String): Path? = resolve(of(project), text)

    /** [resolve] against a given directory of the project, or none. */
    fun resolve(base: Path?, text: String): Path? {
        val named = try {
            text.trim().takeIf { it.isNotEmpty() }?.let(Path::of)
        } catch (_: InvalidPathException) {
            return null
        }
        return when {
            named == null -> base
            named.isAbsolute -> named
            else -> base?.resolve(named)
        }?.normalize()
    }
}
