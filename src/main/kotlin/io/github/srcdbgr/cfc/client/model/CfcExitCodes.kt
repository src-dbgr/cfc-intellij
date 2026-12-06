package io.github.srcdbgr.cfc.client.model

/** The exit codes of cfc the client acts on (`docs/cli.md`); every other outcome is read from the JSON. */
object CfcExitCodes {
    const val SUCCESS: Int = 0

    /** The run was told to end and has tidied up: no partial output, no temporary file. */
    const val CANCELLED: Int = 130
}
