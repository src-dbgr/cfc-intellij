rootProject.name = "cfc-intellij"

plugins {
    // Lets Gradle download the JDK 21 toolchain where none is installed (CI, a fresh machine).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
