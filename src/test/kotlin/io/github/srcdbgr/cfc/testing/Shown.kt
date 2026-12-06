package io.github.srcdbgr.cfc.testing

import java.io.File

/**
 * A path as it is shown on the system the tests run on: cfc writes `display_path`, and the paths
 * in a document, with the separators of the platform, and the plugin shows paths the same way.
 * `shown("project/src/main.rs")` is `project\src\main.rs` on Windows.
 */
fun shown(path: String): String = path.replace('/', File.separatorChar)
