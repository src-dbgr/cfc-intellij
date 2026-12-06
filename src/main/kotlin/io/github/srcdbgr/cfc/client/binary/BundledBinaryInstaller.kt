package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Makes the bundled cfc of a target runnable and tells where it is.
 *
 * The plugin is installed as a directory (the jars in `<plugin>/lib/`, the binaries in `<plugin>/bin/<target>/`), so the
 * binary is a file on disk and is run where it lies if it may be. A zip does not have to keep the
 * executable bit, and the IDE does not have to restore it, so the bit is set if it is missing.
 * Where that is not possible (a plugin directory this user may not write, a file system mounted
 * `noexec`), the binary is copied once to [runDirectory]`/<cfc version>/<target>/` and run from
 * there: a location that is stable for a version, so the copy is made once and found again.
 *
 * @param bundleDirectory the `bin` directory of the plugin; `null` if the plugin has none
 * @param runDirectory where a copy may be put, a directory this user owns (below the system directory of the IDE)
 * @param markExecutable sets the executable bit of a file and tells whether it could
 */
class BundledBinaryInstaller(
    private val bundleDirectory: Path?,
    private val runDirectory: Path,
    private val manifest: BundleManifest,
    private val markExecutable: (Path) -> Boolean = ::markExecutableForAll,
) {
    /** @throws CfcBinaryException if the binary is not there or cannot be made runnable */
    fun install(target: BundledTarget): Path {
        val bundled = bundleDirectory?.resolve(target.triple)?.resolve(target.executableName)
        if (bundled == null || !Files.isRegularFile(bundled)) {
            throw CfcBinaryException(BinaryProblem.BundleMissing(target.triple, bundled?.toString()))
        }
        if (makeExecutable(bundled)) {
            removeCopiesExcept(null)
            return bundled
        }

        val copy = runDirectory.resolve(manifest.cfcVersion).resolve(target.triple).resolve(target.executableName)
        try {
            removeCopiesExcept(manifest.cfcVersion)
            if (!isCopyOf(copy, bundled)) copyAtomically(bundled, copy)
            if (makeExecutable(copy)) return copy
        } catch (e: IOException) {
            throw CfcBinaryException(BinaryProblem.InstallFailed(copy.toString(), e.message ?: e.javaClass.simpleName), e)
        }
        throw CfcBinaryException(BinaryProblem.InstallFailed(copy.toString(), "the file cannot be marked executable"))
    }

    /**
     * Removes the copies earlier versions of the plugin made (and, if the binary now runs where it
     * lies, every copy): they are several megabytes each and nothing refers to them any more.
     * Best effort: a copy that cannot be removed does no harm.
     */
    private fun removeCopiesExcept(version: String?) {
        if (!Files.isDirectory(runDirectory)) return
        try {
            Files.newDirectoryStream(runDirectory).use { copies ->
                copies.filter { it.fileName.toString() != version }.forEach { it.toFile().deleteRecursively() }
            }
        } catch (_: IOException) {
            // See above.
        }
    }

    private fun makeExecutable(file: Path): Boolean = Files.isExecutable(file) || (markExecutable(file) && Files.isExecutable(file))

    private fun isCopyOf(copy: Path, original: Path): Boolean =
        Files.isRegularFile(copy) && Files.mismatch(copy, original) == -1L

    /** Another IDE process may install at the same moment: each writes its own file and moves it in place. */
    private fun copyAtomically(source: Path, destination: Path) {
        Files.createDirectories(destination.parent)
        val temporary = Files.createTempFile(destination.parent, destination.fileName.toString(), ".tmp")
        try {
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING)
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

private fun markExecutableForAll(file: Path): Boolean = file.toFile().setExecutable(true, false)
