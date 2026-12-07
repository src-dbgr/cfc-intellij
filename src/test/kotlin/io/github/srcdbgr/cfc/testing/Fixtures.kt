package io.github.srcdbgr.cfc.testing

/** The outputs of a real cfc, captured by `src/test/fixtures/capture.sh`: of 0.6.0, and of later ones for what they added. */
object Fixtures {
    fun text(name: String): String =
        checkNotNull(Fixtures::class.java.getResourceAsStream("/fixtures/$name")) { "no fixture $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    fun lines(name: String): List<String> = text(name).lines().filter { it.isNotEmpty() }
}
