# Architecture

The plugin is a front end of `cfc`: it runs the command-line tool as a process and shows what
comes back. It implements none of `cfc`'s logic. What it adds is what an IDE adds: a selection, a
form, progress, cancellation, the clipboard, notifications, settings.

## Layers

Dependencies point downwards only. Everything is below `io.github.srcdbgr.cfc`.

```text
actions, toolwindow, settings (page)        UI: what the user clicks
        │
services, notification, ui                  what the plugin does for a project, and how it reports it
        │
context                                     the use cases, in terms of cfc commands; no IDE
        │
client                                      cfc as a typed API; no IDE except the process API
```

| Package            | Responsibility                                                                                         |
| ------------------ | ------------------------------------------------------------------------------------------------------ |
| `client.model`     | The typed world: `CfcOptions` and `CfcCommand` (what is asked), the results, `ProgressEvent`, `CfcError` with its kind, the exceptions, `BinaryProblem`. Plain data. |
| `client.args`      | `CfcArguments`: a command becomes arguments and standard input. The only place that knows option names. |
| `client.json`      | `CfcJson`: standard output and the progress lines become the model. The only place that knows field names. |
| `client.process`   | `CfcProcessRunner` (the seam to the operating system) and `PlatformProcessRunner`, its implementation with the process API of the platform. |
| `client.binary`    | Which executable: `BundledTarget` (platform to target), `BundledBinaryInstaller` (make it runnable), `CfcBinaryResolver` (custom path or bundle), `CfcBinaryVerifier` (`version --json`), `CachingBinaryProvider`. |
| `client`           | `CfcExecutor` (one command on one executable: arguments, process, decoding, failures) and `CfcClient` (the commands as suspending functions on the verified binary). |
| `context`          | `ContextFilters` and `ContextScope` (what the user chose), `ContextScopes` (a selection becomes a root and relative paths), `ContextGenerator` (preview, measure, render, save). |
| `settings`         | `CfcSettings` (application), `CfcProjectSettings` (what the tool window remembers), `CfcConfigurable` (the settings page). |
| `services`         | `CfcService` (application; the composition root of the client) and `LlmContextService` (project; runs the use cases as background tasks). |
| `notification`     | `CfcNotifier` (what a run did or why it failed) and `Presentation` (the one mapping from model values to texts). |
| `actions`, `toolwindow`, `ui` | The two context menu actions, the tool window (form, table), and small UI helpers (save dialog, Project view selection). |

## Single sources of truth

- **One options model.** An action and the tool window both describe a run as a `ContextSpec`
  (source and `ContextFilters`); `ContextGenerator` is the one place where that becomes
  `CfcOptions`, and `CfcArguments` the one place where those become arguments. `plan` and `concat`
  are built from the same options, so a preview is the preview of exactly the run that follows.
- **One bundle description.** `gradle/cfc-binaries.properties` pins the version and the checksums.
  The build downloads by it and generates `cfc-bundle.properties` from it, which the plugin reads.
  The targets appear a second time, as the enum `BundledTarget`; a test compares the two.
- **One wording.** Skip reasons, error kinds and binary problems are values in the client and are
  worded in `Presentation` only.

## Decisions

### The selection goes through standard input

Selected files are never arguments: they are written NUL-terminated to standard input
(`--files-from=- --null`), so a selection of any size and with any file name fits. Options with a
value are written `--name=value`, and the root follows `--`, so no value or path is ever taken
for an option.

`cfc` takes a selection as a list of files. A selected **folder** is resolved to its files by `cfc`
itself: a `plan` of the root with the same filters lists what would be embedded (ignore files
respected), and the plugin keeps what lies below the folder. The plugin decides nothing about a
file except whether its path is below a selected folder. (`--include` patterns were not used for
this: `--include` and `--file` intersect, so files and folders could not be mixed in one run, and
many folders would again be a long command line.)

The **root** is the project directory whenever the selection lies in it, because `cfc` reads
ignore files from the root downwards: run from a subfolder, the `.gitignore` of the project would
not apply.

### Threading: coroutines

The platform's current guidance for 2024.1 and later is coroutines; `Task.Backgroundable` and
`ProgressIndicator` are the older API. So:

- `LlmContextService` is a project service with an injected `CoroutineScope`; every operation is a
  coroutine wrapped in `withBackgroundProgress(project, title, cancellable = true)`. The `--progress`
  events of `cfc` (which arrive on the thread that reads its output, faster than anybody can read)
  go through a conflated channel to one coroutine that shows the latest: the scan as a step without
  a known end, then "file _n_ of _m_" as the fraction.
- Nothing blocks the UI thread: the process runs on `Dispatchers.IO`, the answer is parsed on
  `Dispatchers.Default` (the executor never works on its caller's thread), the virtual file system
  is read in `readAction { }`, the clipboard and the form are touched on `Dispatchers.EDT`. The
  actions update on a background thread (`ActionUpdateThread.BGT`).
- **Cancellation** is coroutine cancellation (the cross of the progress indicator cancels the
  task's job). `PlatformProcessRunner` catches it, interrupts the process through
  `KillableProcessHandler` (SIGINT on Unix, Ctrl-C on Windows; `cfc` answers both by ending cleanly
  with exit code 130), and **waits for the process** before the cancellation travels on, so when
  the task is gone the temporary file is gone too. A process that does not end within ten seconds
  is killed; if a cancelled process ended in any other way than with 130, the temporary file `cfc`
  documents (`.<name>.<pid>.<n>.tmp`) is removed by the plugin.

### JSON: Gson, as a tree

`cfc` promises that within a schema version fields and enumeration values are only added. The
reader therefore takes the fields it knows out of a JSON tree and never looks at the rest; unknown
enumeration values become "something else" (`SkipReason.OTHER`, `CfcErrorKind.UNKNOWN`, a progress
event that is skipped). A field the schema promises that is missing or of another type is a
`CfcProtocolException` that names the field.

Gson was chosen over kotlinx.serialization because every IDE ships it as part of the platform, and
because it needs no compiler plugin: code generated by the serialization plugin of the Kotlin
version the plugin is built with would have to match the serialization runtime of every IDE from
2025.1 on, which the IDE dictates. The tree API of Gson has been stable for a decade. Data classes
are not filled by reflection (which would ignore Kotlin's nullability); the mapping is explicit.

### The bundled binary

A plugin is installed as a directory, so the binaries lie beside `lib/` as files
(`bin/<target>/cfc`) and can be run where they are; nothing has to be unpacked from a jar. The
plugin finds that directory from the jar its own classes were loaded from (the API of the plugin
manager that would name it is internal in recent IDEs). The zip
keeps the executable bit, but the plugin does not rely on it: `BundledBinaryInstaller` sets it if
it is missing, and if it cannot (a read-only plugin directory) copies the binary once to
`<IDE system directory>/cfc-intellij/<cfc version>/<target>/`, a location that is stable for a
version. `CfcBinaryVerifier` then asks `cfc version --json` and requires schema version 1 and the
features the client uses. The answer is cached until the path in the settings or the file changes;
a failure is not cached.

Every way this can go wrong is a `BinaryProblem` value (unsupported platform, bundle missing,
custom path not found, incompatible schema, …), worded in one place and shown with a link to the
settings.

### Platform versions

- `sinceBuild` is 251 (2025.1) and the plugin is compiled against 2025.1, so an API that 2025.1
  lacks does not compile. `untilBuild` is open; the Plugin Verifier checks newer IDEs.
- The plugin runs on the Kotlin standard library of the IDE, which is 2.1 in 2025.1. The code is
  therefore compiled with language and API version 2.1, by Kotlin 2.4, the last compiler that still
  supports it. Raising `sinceBuild` to 253 would lift that restriction.
- The only declared dependency is `com.intellij.modules.platform`.
- **Stable API only.** `verifyPlugin` fails not only on incompatibilities but on any use of API that
  is internal, experimental, deprecated or scheduled for removal, against 2025.1, 2025.3, 2026.3 and
  PyCharm 2026.3 (an IDE without the Java plugin). This is why progress is reported through
  `reportSequentialProgress` (the raw reporter is experimental) and why the compiler is told not to
  copy the default methods of platform interfaces into the plugin's classes (`jvmDefault`).

## Tests

| Kind        | What                                                                                                   |
| ----------- | ------------------------------------------------------------------------------------------------------ |
| Unit        | Arguments from options; JSON and progress parsing of outputs captured from a real `cfc` 0.6.0 (`src/test/fixtures/capture.sh` regenerates them), plus what a later `cfc` may add; binary resolution per OS and architecture; the executor, verifier and cache against a fake process; scopes and use cases. |
| Integration | The client against the bundled `cfc` on a temporary project: plan, concat, a selection on standard input, too large, usage and other errors, cancellation (no temporary file left, and not by killing). |
| Platform    | In a light IDE, with the plugin loaded from a sandbox laid out as an installation: the registrations of `plugin.xml`, when the actions are enabled, the settings and their persistence, the form and the settings page, and the service from a selection to the clipboard and the notifications, with the bundled `cfc` found beside the plugin's jar. |
