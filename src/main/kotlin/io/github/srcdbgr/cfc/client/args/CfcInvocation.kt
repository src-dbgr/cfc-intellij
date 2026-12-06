package io.github.srcdbgr.cfc.client.args

/** A command line of cfc (without the executable) and what goes to its standard input. */
class CfcInvocation(val arguments: List<String>, val stdin: ByteArray?) {
    override fun toString(): String = "cfc ${arguments.joinToString(" ")}" + if (stdin != null) " < (${stdin.size} bytes)" else ""
}
