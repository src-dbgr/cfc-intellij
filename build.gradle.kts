import cfcbuild.CfcRelease
import cfcbuild.DownloadCfcArchives
import cfcbuild.ExtractCfcBinaries
import cfcbuild.GenerateCfcBundleManifest
import cfcbuild.hostCfcTarget
import org.jetbrains.changelog.Changelog
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    // Kotlin 2.4 is the last compiler that still writes language version 2.1, which 2025.1 needs (see below).
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("org.jetbrains.changelog") version "2.5.0"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

val cfcRelease = CfcRelease.load(layout.projectDirectory.file("gradle/cfc-binaries.properties").asFile)

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity(providers.gradleProperty("platformVersion"))
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
    // The platform test framework refers to opentest4j and does not bring it.
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        // The plugin runs on the Kotlin standard library of the IDE, and 2025.1 ships 2.1: the code may
        // use nothing newer. The compiler calls that language version deprecated; it is the price of
        // supporting 2025.1 and is paid knowingly, so that one warning is silenced and every other is an error.
        apiVersion = KotlinVersion.KOTLIN_2_1
        languageVersion = KotlinVersion.KOTLIN_2_1
        freeCompilerArgs.add("-Xsuppress-version-warnings")
        allWarningsAsErrors = true
    }
}

// --- The bundled cfc -------------------------------------------------------------------------

val downloadCfcArchives = tasks.register<DownloadCfcArchives>("downloadCfcArchives") {
    description = "Downloads the pinned cfc release archives and verifies their SHA-256."
    cfcVersion = cfcRelease.version
    baseUrl = cfcRelease.baseUrl
    checksums = cfcRelease.checksums
    archivesDirectory = layout.buildDirectory.dir("cfc/archives")
}

val extractCfcBinaries = tasks.register<ExtractCfcBinaries>("extractCfcBinaries") {
    description = "Extracts cfc and its licenses from the verified archives, per target."
    cfcVersion = cfcRelease.version
    targets = cfcRelease.targets
    archivesDirectory = downloadCfcArchives.flatMap { it.archivesDirectory }
    bundleDirectory = layout.buildDirectory.dir("cfc/bundle")
}

val generateCfcBundleManifest = tasks.register<GenerateCfcBundleManifest>("generateCfcBundleManifest") {
    description = "Generates the resource that names the bundled cfc version and targets."
    cfcVersion = cfcRelease.version
    targets = cfcRelease.targets
    resourcesDirectory = layout.buildDirectory.dir("generated/cfcBundle")
}

sourceSets.main {
    resources.srcDir(generateCfcBundleManifest)
}

// --- The plugin ------------------------------------------------------------------------------

changelog {
    groups.empty()
    repositoryUrl = "https://github.com/src-dbgr/cfc-intellij"
}

intellijPlatform {
    pluginConfiguration {
        id = providers.gradleProperty("pluginId")
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            // No upper bound: the plugin uses stable API only, and the Plugin Verifier watches new IDEs.
            untilBuild = provider { null }
        }
        // The change notes are the section of CHANGELOG.md for this version (or "Unreleased" before a release).
        // A local value, so that the provider does not capture the build script (configuration cache).
        val changelog = project.changelog
        changeNotes = providers.gradleProperty("pluginVersion").map { pluginVersion ->
            changelog.renderItem(
                (changelog.getOrNull(pluginVersion) ?: changelog.getUnreleased()).withHeader(false).withEmptySections(false),
                Changelog.OutputType.HTML,
            )
        }
    }

    pluginVerification {
        ides {
            // The oldest supported IDE, the first unified IntelliJ IDEA, the newest release, and an IDE
            // without the Java plugin (the plugin depends on com.intellij.modules.platform only).
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("platformVersion"))
            create(IntelliJPlatformType.IntellijIdea, "2025.3.6.3")
            create(IntelliJPlatformType.IntellijIdea, "2026.3.1")
            create(IntelliJPlatformType.PyCharm, "2026.3.1")
        }
    }
}

tasks {
    prepareSandbox {
        // <plugin>/bin/<target>/{cfc, LICENSE, cl100k_base.vocab.LICENSE}: beside lib/, not inside a jar,
        // so that the executable can be run where it lies.
        from(extractCfcBinaries) {
            into(pluginName.map { "$it/bin" })
        }
    }

    buildPlugin {
        // Archives get the same permissions for every file; the executables keep their bit, so that an
        // installer that restores permissions installs them ready to run. (The plugin does not rely on it.)
        filesMatching(listOf("**/bin/*/cfc", "**/bin/*/cfc.exe")) {
            permissions { unix("rwxr-xr-x") }
        }
    }

    test {
        // The tests run the cfc the plugin bundles for this machine; CFC_TEST_BINARY names another one.
        val bundle = extractCfcBinaries.flatMap { it.bundleDirectory }
        val hostTarget = hostCfcTarget()
        inputs.dir(bundle).withPropertyName("cfcBundle").withPathSensitivity(PathSensitivity.RELATIVE)
        jvmArgumentProviders += CommandLineArgumentProvider {
            listOfNotNull(
                "-Dcfc.test.bundle=${bundle.get().asFile.absolutePath}",
                hostTarget?.let { "-Dcfc.test.target=$it" },
            )
        }
    }
}
