# Contributing

Thank you for looking into the plugin. A bug report, a wish and a question are as welcome as a
change: for each of the three, please open an
[issue](https://github.com/src-dbgr/cfc-intellij/issues/new/choose), which has a form of its own.
Two things go elsewhere:

- **A vulnerability** is reported privately, see [`SECURITY.md`](SECURITY.md).
- **A problem of `cfc` itself** (which files are taken, how they are decoded, what a document looks
  like, at a shell as in the IDE) belongs to
  [its repository](https://github.com/src-dbgr/context-file-concat/issues): the plugin runs `cfc`
  and implements none of its logic.

## Building and running

Needs a JDK 21 (Gradle downloads one if none is installed) and a network connection for the first
build: it downloads the IDE the plugin is compiled against (`platformVersion` in
`gradle.properties`) and the pinned `cfc` archives, which it verifies by their SHA-256. Gradle
comes with the wrapper.

```sh
./gradlew buildPlugin    # build/distributions/cfc-intellij-<version>.zip
./gradlew runIde         # the IDE the plugin is compiled against, with the plugin, in a sandbox
./gradlew runLocalIde -PlocalIdePath="/Applications/IntelliJ IDEA.app"   # the same in an IDE installed here
```

## Tests and checks

```sh
./gradlew build          # compile, test, check: what every pull request has to pass
./gradlew test           # the tests alone
./gradlew verifyPlugin   # JetBrains Plugin Verifier against the IDEs listed in build.gradle.kts (downloads several GB)
```

The workflow [`.github/workflows/build.yml`](.github/workflows/build.yml) runs on every pull
request: `build` and `buildPlugin` on Linux, `test` on macOS (arm64 and x64) and Windows, and
`verifyPlugin` in a job of its own. The Plugin Verifier need not be run locally for most changes;
run it when a change touches the API of the IDE the plugin uses.

The tests run the bundled `cfc` of the machine they run on. `CFC_TEST_BINARY=/path/to/cfc` makes
them run another one (needed where none is bundled, e.g. Linux arm64; without it the tests that
need a `cfc` are skipped there). What kinds of tests there are, and what each covers, is in the
section "Tests" of [`docs/architecture.md`](docs/architecture.md).

## Where things are

- [`docs/architecture.md`](docs/architecture.md): the layers, the single sources of truth and the
  decisions behind them. Read it before a change that crosses a layer; a test holds the layering.
- [`gradle/cfc-binaries.properties`](gradle/cfc-binaries.properties): the `cfc` release that is
  bundled. To bundle another one, change the version and the checksums there, and nothing else.
- [`docs/publishing.md`](docs/publishing.md): signing, and how a release is made. A release is made
  by the maintainer, by a tag; a pull request neither sets the version nor tags.

## Commits

The subject is a type, optionally the part of the plugin in parentheses, a colon and a sentence
that says what holds from now on, not what was done. It does not start with a capital unless a
name does:

```text
fix: a cfc that cannot keep to its project is not run in a project that is not trusted
fix(toolwindow): disable the actions at once, and tell the toolbar
test: only a machine no cfc is bundled for skips the tests that need one
```

The types in use are `feat`, `fix`, `perf`, `refactor`, `test`, `docs`, `build`, `ci` and `release`
(the last for the commit of a release, which the maintainer makes). The why goes into the body. One
commit per change that stands on its own.

## Pull requests

1. Fork the repository (or, with write access, branch off `main`): `fix/…`, `feat/…`, `docs/…`.
2. Make the change, with a test that fails without it where one can be written.
3. Keep the documentation true: `README.md` for what a user sees, `docs/architecture.md` for a
   decision.
4. If a user can notice the change, describe it under "Unreleased" in
   [`CHANGELOG.md`](CHANGELOG.md), in the words of a user ([Keep a Changelog](https://keepachangelog.com/en/1.1.0/)).
5. Run `./gradlew build`, open the pull request against `main`, and wait for the workflow to be green.

For a larger change, an issue first saves work on both sides.

By contributing you agree that your contribution is licensed under the [MIT license](LICENSE) of
the project.
