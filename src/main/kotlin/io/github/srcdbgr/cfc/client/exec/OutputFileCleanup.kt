package io.github.srcdbgr.cfc.client.exec

import io.github.srcdbgr.cfc.client.model.ConcatDestination
import java.io.IOException
import java.nio.file.Files

/**
 * Tidies up after a cfc that could not, while it wrote an output file. A cfc that is cancelled
 * removes its temporary file itself; one that is killed, or dies, cannot. The name of that file is
 * documented (`.<name>.<pid>.<n>.tmp` beside the output file), and with the process id it is known
 * to be the file of that very process, which no longer exists. (For an output name beyond 200
 * bytes cfc shortens the name; such a leftover is not found and stays, hidden and harmless.)
 */
internal object OutputFileCleanup {
    private const val SUFFIX = ".tmp"

    fun removeLeftovers(destination: ConcatDestination, pid: Long) {
        val output = (destination as? ConcatDestination.ToFile)?.file ?: return
        val directory = output.toAbsolutePath().parent ?: return
        val prefix = ".${output.fileName}.$pid."
        try {
            Files.newDirectoryStream(directory) { entry -> isTemporaryFile(entry.fileName.toString(), prefix) }
                .use { leftovers -> leftovers.forEach(Files::deleteIfExists) }
        } catch (_: IOException) {
            // Nothing to be done about it: the file is hidden and never mistaken for the document.
        }
    }

    private fun isTemporaryFile(name: String, prefix: String): Boolean {
        if (!name.startsWith(prefix) || !name.endsWith(SUFFIX)) return false
        val counter = name.substring(prefix.length, name.length - SUFFIX.length)
        return counter.isNotEmpty() && counter.all(Char::isDigit)
    }
}
