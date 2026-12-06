package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.CfcExecutor
import io.github.srcdbgr.cfc.client.json.CfcJson
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.VersionInfo
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Asks an executable what it is (`cfc version --json`) and accepts it only if it writes the JSON
 * schema this plugin reads and has the abilities the plugin relies on.
 */
class CfcBinaryVerifier(private val executor: CfcExecutor, private val timeout: Duration = 15.seconds) {
    /** @throws CfcBinaryException if the executable is no cfc this plugin can talk to */
    suspend fun verify(executable: Path): VersionInfo {
        val path = executable.toString()
        val version = try {
            withTimeoutOrNull(timeout) { executor.execute(executable, CfcCommand.Version) }
                ?: throw CfcBinaryException(BinaryProblem.NotRunnable(path, "no answer within $timeout"))
        } catch (e: CfcSchemaException) {
            throw CfcBinaryException(BinaryProblem.IncompatibleSchema(path, e.found, e.supported), e)
        } catch (e: CfcFailedException) {
            // A cfc from before `version` existed takes the word for a project and fails.
            throw CfcBinaryException(BinaryProblem.NotRunnable(path, e.error.message), e)
        } catch (e: CfcProtocolException) {
            throw CfcBinaryException(BinaryProblem.NotRunnable(path, e.message.orEmpty()), e)
        }
        if (version.schemaVersion != CfcJson.SCHEMA_VERSION) {
            throw CfcBinaryException(BinaryProblem.IncompatibleSchema(path, version.schemaVersion, CfcJson.SCHEMA_VERSION))
        }
        val missing = REQUIRED_FEATURES - version.features
        if (missing.isNotEmpty()) {
            throw CfcBinaryException(BinaryProblem.MissingFeatures(path, version.version, missing))
        }
        return version
    }

    companion object {
        /** `--files-from`, `--progress` and `--include-document`: what the client's invocations use. */
        val REQUIRED_FEATURES: Set<String> = setOf("files_from", "progress", "include_document")
    }
}
