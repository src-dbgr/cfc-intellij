package io.github.srcdbgr.cfc.testing

/** The outputs of a real cfc 0.6.0, captured by `src/test/fixtures/capture.sh`. */
object Fixtures {
    fun text(name: String): String =
        checkNotNull(Fixtures::class.java.getResourceAsStream("/fixtures/$name")) { "no fixture $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    fun lines(name: String): List<String> = text(name).lines().filter { it.isNotEmpty() }
}
