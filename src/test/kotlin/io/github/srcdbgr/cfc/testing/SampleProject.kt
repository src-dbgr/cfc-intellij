package io.github.srcdbgr.cfc.testing

import java.nio.file.Files
import java.nio.file.Path

/** A small project on disk for cfc to read. */
class SampleProject(val root: Path) {
    init {
        write(".gitignore", "*.log\nbuild/\n")
        write("README.md", "# Sample\n")
        write("src/main.rs", "fn main() {}\n")
        write("src/util/strings.rs", "pub fn shout(s: &str) -> String { s.to_uppercase() } // TODO\n")
        write("docs/guide.md", "# Guide\n")
        write("debug.log", "ignored by .gitignore\n")
        write("build/out.txt", "ignored by .gitignore\n")
        Files.write(root.resolve("logo.png"), byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0, 0, 0))
    }

    fun write(relativePath: String, content: String): Path {
        val file = root.resolve(relativePath)
        Files.createDirectories(file.parent)
        return Files.writeString(file, content)
    }

    /** Makes the project large enough that a run takes a while. */
    fun grow(directories: Int = 40, filesPerDirectory: Int = 250, bytesPerFile: Int = 4096) {
        val content = "y".repeat(bytesPerFile)
        repeat(directories) { d ->
            val directory = Files.createDirectories(root.resolve("large/d$d"))
            repeat(filesPerDirectory) { f -> Files.writeString(directory.resolve("f$f.txt"), content) }
        }
    }
}
