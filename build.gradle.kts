import cfcbuild.CfcRelease
import cfcbuild.DownloadCfcArchives
import cfcbuild.ExtractCfcBinaries
import cfcbuild.GenerateCfcBundleManifest
import cfcbuild.VerifyCfcLicenses
import org.jetbrains.changelog.Changelog
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask.FailureLevel
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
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
        // Interfaces of the platform have methods with bodies. Without this the compiler copies each of them
        // into every implementing class, which then calls API it never meant to (deprecated, internal).
        jvmDefault = JvmDefaultMode.NO_COMPATIBILITY
        allWarningsAsErrors = true
    }
}

// --- The bundled cfc -------------------------------------------------------------------------

val downloadCfcArchives = tasks.register<DownloadCfcArchives>("downloadCfcArchives") {
    description = "Downloads the pinned cfc release archives and verifies their SHA-256."
    cfcVersion = cfcRelease.version
    baseUrl = cfcRelease.baseUrl
    targets = cfcRelease.targets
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

val verifyCfcLicenses = tasks.register<VerifyCfcLicenses>("verifyCfcLicenses") {
    description = "Checks that the license texts in licenses/ are those of the bundled cfc release."
    group = "verification"
    copies = mapOf("LICENSE" to "cfc-LICENSE", "cl100k_base.vocab.LICENSE" to "cl100k_base.vocab.LICENSE")
    licensesDirectory = layout.projectDirectory.dir("licenses")
    bundleDirectory = extractCfcBinaries.flatMap { it.bundleDirectory }
    marker = layout.buildDirectory.file("cfc/licenses-verified")
}

tasks.named("check") {
    dependsOn(verifyCfcLicenses)
}

// --- The plugin ------------------------------------------------------------------------------

changelog {
    groups.empty()
    repositoryUrl = "https://github.com/src-dbgr/cfc-intellij"
}

/** The Marketplace channel of a version: the name of its pre-release part (`0.2.0-beta.1` gives `beta`), else `default`. */
fun releaseChannel(version: String): String = version.substringAfter('-', "").substringBefore('.').ifEmpty { "default" }

intellijPlatform {
    // Nothing to instrument: the plugin is Kotlin only (its nullability is checked by the compiler) and has no UI forms.
    instrumentCode = false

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

    // Signing and publishing take what they need from the environment, and from nowhere else: no key, no
    // certificate and no token is ever in the repository or in a Gradle property (docs/publishing.md).
    // The key and the certificate are given as their files are, with their line ends.
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // The channel follows from the version: 0.2.0 goes to the default (stable) channel, a pre-release
        // such as 0.2.0-beta.1 to the channel of its name ("beta"), which only those see who added it.
        channels = providers.gradleProperty("pluginVersion").map { listOf(releaseChannel(it)) }
    }

    pluginVerification {
        // Not only what breaks: the plugin is to use no API that is internal, experimental, deprecated or
        // not meant to be extended or overridden. The IDEs below are pinned, so the verdict does not change
        // under an unchanged plugin.
        failureLevel = listOf(
            FailureLevel.COMPATIBILITY_PROBLEMS,
            FailureLevel.INVALID_PLUGIN,
            FailureLevel.MISSING_DEPENDENCIES,
            FailureLevel.INTERNAL_API_USAGES,
            FailureLevel.EXPERIMENTAL_API_USAGES,
            FailureLevel.DEPRECATED_API_USAGES,
            FailureLevel.SCHEDULED_FOR_REMOVAL_API_USAGES,
            FailureLevel.NON_EXTENDABLE_API_USAGES,
            FailureLevel.OVERRIDE_ONLY_API_USAGES,
            FailureLevel.PLUGIN_STRUCTURE_WARNINGS,
        )
        ides {
            // The oldest supported IDE, the first unified IntelliJ IDEA, the newest release, and an IDE
            // without the Java plugin (the plugin depends on com.intellij.modules.platform only).
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("platformVersion"))
            create(IntelliJPlatformType.IntellijIdea, "2025.3.6.3")
            create(IntelliJPlatformType.IntellijIdea, "2026.3.1")
            create(IntelliJPlatformType.PyCharm, "2026.3.0.2")
        }
    }
}

// ./gradlew runLocalIde -PlocalIdePath="/Applications/IntelliJ IDEA.app" runs the plugin in an IDE that is
// installed on this machine, instead of the one the plugin is compiled against (runIde).
providers.gradleProperty("localIdePath").orNull?.let { path ->
    intellijPlatformTesting.runIde.register("runLocalIde") {
        localPath = file(path)
    }
}

tasks {
    // Without a key there is nothing to sign with: a build on a machine that has none (every build but a
    // release) is not to fail for it. The release workflow checks that the key is there before it gets here.
    signPlugin {
        val certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        onlyIf("CERTIFICATE_CHAIN is set (see docs/publishing.md)") { certificateChain.isPresent }
    }

    // What is verified is what was just signed.
    verifyPluginSignature {
        dependsOn(signPlugin)
    }

    // Every sandbox (the one that is zipped, the one of runIde, the one the tests load the plugin from) gets
    // <plugin>/bin/<target>/{cfc, LICENSE, cl100k_base.vocab.LICENSE}: beside lib/, not inside a jar, so that
    // the executable can be run where it lies.
    withType<PrepareSandboxTask>().configureEach {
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
        // The tests of the client run the cfc that is bundled for this machine; CFC_TEST_BINARY names another one.
        // (The tests inside the IDE find it as an installed plugin does: in the sandbox, beside its jar.)
        val bundle = extractCfcBinaries.flatMap { it.bundleDirectory }
        inputs.dir(bundle).withPropertyName("cfcBundle").withPathSensitivity(PathSensitivity.RELATIVE)
        // Which cfc the tests run is an input of theirs: results with one are not results with another.
        inputs.property("cfcTestBinary", providers.environmentVariable("CFC_TEST_BINARY").orElse(""))
        providers.environmentVariable("CFC_TEST_BINARY").orNull?.let { inputs.file(it).withPropertyName("cfcTestBinaryFile") }
        jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dcfc.test.bundle=${bundle.get().asFile.absolutePath}") }
    }
}
