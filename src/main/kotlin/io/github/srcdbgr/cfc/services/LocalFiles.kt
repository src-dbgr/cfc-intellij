package io.github.srcdbgr.cfc.services

import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path

/**
 * Which virtual files cfc can read: those that are files on the disk of this machine. A file
 * inside an archive, in memory or on a remote system has no path cfc could be given.
 */
object LocalFiles {
    /** The path of the file on disk; `null` if it has none. */
    fun pathOf(file: VirtualFile): Path? = if (file.isInLocalFileSystem) file.fileSystem.getNioPath(file) else null

    fun isLocal(file: VirtualFile): Boolean = pathOf(file) != null
}
