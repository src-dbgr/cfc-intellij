# Architecture

The plugin is a front end of `cfc`: it runs the command-line tool as a process and shows what
comes back. It implements none of `cfc`'s logic. What it adds is what an IDE adds: a selection, a
form, progress, cancellation, the clipboard, notifications, settings.

## Layers

Everything is below `io.github.srcdbgr.cfc`. Every package has a rank, and a file imports from its
own package and from packages of a **lower** rank only; packages of one rank do not know each
other. So there is no cycle between packages. `LayeringTest` reads every source file and fails the
build on a reference upwards or sideways, be it an import or a qualified name in the code; the list
below is the list of that test. (It reads text: a reference that names no package, such as one
through reflection over a string, it cannot see.) The same test holds the client and the use cases
free of the IDE: nothing in `client.*` or `context` refers to `com.intellij`, except
`client.process`, which runs the process with the platform's API.

| Rank | Package            | Responsibility                                                                                    |
| ---- | ------------------ | ------------------------------------------------------------------------------------------------- |
| 0    | (root)             | `CfcBundle` (the texts), `CfcIcons`, `CfcPlugin` (identifiers of `plugin.xml`).                    |
| 1    | `client.model`     | The typed world: `CfcFilters`, `CfcOptions`, `CfcCommand` (what is asked), the results, `FileFilter`, `ProgressEvent`, `CfcError` with its kind, the exceptions, `BinaryProblem`, `CfcCapabilities`. Plain data. |
| 2    | `client.args`      | `CfcArguments`: a command becomes arguments and standard input. The only place that knows option names. |
| 2    | `client.json`      | `CfcJson`: standard output (as a stream) and the progress lines become the model. The only place that knows field names. |
| 3    | `client.process`   | `CfcProcessRunner` (the seam to the operating system) and `PlatformProcessRunner`, its implementation with the process API of the platform. |
| 4    | `client.exec`      | `CfcExecutor`: one command on one executable (arguments, process, decoding, limits, failures).    |
| 5    | `client.binary`    | Which executable: `BundleManifest` and `BundledTarget` (what is bundled, as the build says), `BundledBinaryInstaller` (make it runnable), `CfcBinaryResolver` (custom path or bundle), `CfcBinaryVerifier` (`version --json`), `CachingBinaryProvider`, `VerifiedBinary`. |
| 6    | `client`           | `CfcClient`: the commands as suspending functions on the verified binary, and what it can do.     |
| 7    | `context`          | `ContextScope` and `ContextScopes` (a selection becomes a root and relative paths), `ContextGenerator` (preview, measure, render, save), `BaseBranch` (the branch that is suggested to tell changes from), `ForeignText` (which characters of somebody else's text do not show). No IDE. |
| 8    | `settings`         | State only: `CfcSettings` (application), `CfcProjectSettings` (what the tool window remembers, and the conversion between the model and what the IDE stores). |
| 9    | `presentation`     | `Presentation`, `FormatNames`: the one mapping from model values to texts.                         |
| 10   | `notification`     | `CfcNotifier` (what a run did or why it did not) and `UserPrompts`, the interface through which a notification asks for a dialog. |
| 11   | `services`         | `CfcService` (application; the composition root of the client), `LlmContextService` (project; the use cases) and its parts: `ContextRequestResolver`, `BackgroundProgress`, `ClipboardWriter`, `ProjectDirectory`. |
| 12   | `ui`               | Dialogs and shared fields: `SaveTargetChooser`, `RevisionPrompt`, `ProjectViewSelection`, `IdeUserPrompts` (implements `UserPrompts`), the size, token, list and format fields. |
| 13   | `settings.ui`      | `CfcConfigurable`, the settings page.                                                              |
| 13   | `toolwindow`       | The tool window: `ContextForm`, `FileTable`, `LlmContextPanel`.                                    |
| 13   | `actions`          | The context menu actions: on a selection, and on the changed files of its root.                    |

Two places invert a dependency instead of pointing upwards:

- A notification offers "Configure…" and "Save to File Instead…", which need dialogs. `CfcNotifier`
  knows `UserPrompts`, an interface of its own package; the implementation with the dialogs of the
  IDE (`ui.IdeUserPrompts`) is a project service that `plugin.xml` binds to the interface.
- `CfcClient` does not resolve its executable: it is given a `CfcBinaryProvider`.

## Single sources of truth

- **One definition of the filters.** `CfcFilters` is the class the plugin works with: the form of
  the tool window edits one, and `CfcOptions` carries one to `CfcArguments`, the only place where
  an option gets its name. `plan` and `concat` are built from the same options, so a preview is the
  preview of exactly the run that follows. The model is immutable and knows no IDE, and the IDE's
  serializer wants properties it can assign, so what a project stores is a state class of its own
  (`CfcProjectSettings.FiltersState`) that repeats the properties, with the conversion beside it.
  That is the one repetition; a test compares the two sets of properties, so a filter cannot be
  added to one and forgotten in the other.
- **One description of the bundle.** `gradle/cfc-binaries.properties` pins the version and, per
  target, the operating system, the processor and the checksum of the archive. The build downloads
  by it and generates `cfc-bundle.properties` from it; the plugin reads that and has no list of
  targets and no version of its own. Raising the bundled version changes that one file.
- **One place that knows what a `cfc` can do.** `CfcCapabilities` reads the `features` of
  `cfc version --json`. `ContextGenerator` asks it and falls back (below), and whoever offers
  something only some `cfc` can do asks it for that ability by its property (`changed`,
  `tokenBudget`); nothing else looks at a version or at the name of a feature.
- **One wording.** Skip reasons, error kinds and binary problems are values in the client and are
  worded in `Presentation` only.
- **One project directory.** `ProjectDirectory` is the only notion of it.

## Decisions

### The root of a run

The root decides what `cfc` scans, what the paths of a document begin with, and, for a `cfc` that
reads ignore files from its root downwards only, which ignore files apply. `ContextScopes` chooses
it per selected item, from three things: the place of the project that holds the item (the
outermost of its directory and its content roots that does), the repository that holds it (the nearest directory upwards with
a `.git` entry: a directory in a clone, a file in a work tree or a submodule; found on disk, off
the UI thread, independent of the IDE's version control plugins), and what the `cfc` in use says
about ignore files (`CfcCapabilities.ignoreFilesAbove`).

| The item is …                                   | `cfc` applies the ignore files above its root (`ignore_files_above`) | `cfc` reads them from its root downwards only (0.6.0) |
| ----------------------------------------------- | ------------------------------------------- | ------------------------------------------ |
| in the project, the repository is at or below the project place | the repository                 | the repository                             |
| in the project, the repository is above it      | **the project place**                       | **the repository**                         |
| in the project, in no repository                | the project place                           | the project place                          |
| outside of the project                          | its repository, else the item's own directory | the same                                  |

- **Why the project, with a `cfc` that reads upwards.** Nothing outside the project is scanned,
  the paths begin with the name of the project, and the ignore files of the repository apply all
  the same, because `cfc` reads them itself. A run from the repository would buy nothing and cost
  a larger scan and longer paths.
- **Why the repository, with a `cfc` that does not.** From `repo/backend` such a `cfc` embeds what
  `repo/.gitignore` names. The only way to have the rules of the repository applied is to run
  from its root and restrict the run to what was selected.
- **The upper bound.** A repository that is, or holds, the user's home directory is never taken,
  with either kind of `cfc` and also for items outside of the project (`ContextScopes` is given the
  home directory; the tests give it another one). The two are compared as the directories they
  are, links resolved: a home directory may lie behind a link, and the project may have been opened
  by the other name. Dotfiles kept in git make the home directory a
  repository; a run from there would walk the whole of it, on macOS with prompts for access to
  Documents and Desktop, for a project somewhere inside. The root is then the project place. The
  trade-off: with 0.6.0 the ignore files above the project do not apply in that setup. It is the
  smaller harm, it is documented in the README, and a `cfc` with `ignore_files_above` does not have
  the gap: for it the project is the root anyway, and if an ignore file up there hides everything,
  it says which (`ignored_from_above`), and the notification names the file.

A selection whose parts have different roots is refused (`ScopeResolution.SeveralRoots`): the
plugin never makes a common ancestor the root. Running once per root and joining the documents
was not done: one document has one tree, one header and one token count.

The directory mode of the tool window (`ContextScopes.ofDirectory`): a `cfc` that applies the
ignore files above its root is given the named directory as its root (what was named, with its
tree); for the other kind the directory is a part of its repository, within the same upper bound.

### Selections, and what a `cfc` can do

The selection is never arguments: it is written NUL-terminated to standard input
(`--files-from=- --null`), so a selection of any size and with any file name fits. Options with a
value are written `--name=value`, and the root follows `--`.

The root aside, two abilities that came after `cfc` 0.6.0 decide how a selection is run. `ContextGenerator` uses
each when the verified binary names it in its `features`:

| Ability (`features`)     | With it                                               | Without it (the fallback, as with 0.6.0)           |
| ------------------------ | ----------------------------------------------------- | -------------------------------------------------- |
| `directories_in_files`   | Selected folders are named in the list like files, in one run. A folder stands for the files the scan lists below it; one the scan does not list comes back with the skip reason `ignored`. | A `plan` of the root with the same filters lists what would be embedded (ignore files respected); the plugin keeps the files with a block in the document that lie below a selected folder, and names those. It decides nothing about a file but that. |
| `tree_selection`         | `--tree=selection`: the tree shows the files of the document and the folders that lead to them. | A selection gets `--no-tree`: the tree of `cfc` is then the tree of its root, and one small file would carry the listing of a repository. |

With both, a run of a selection names its files and does not show the project, which is the case
`cfc` does not walk the project for. `--tree` and `--no-tree` exclude each other; `CfcArguments`
writes one of them at most, and never the default scope, which a `cfc` from before the option
does not know.

A document without the content of any file is not produced (`NothingToEmbedException`). A copy
checks the result before it touches the clipboard. A save must not let an earlier file be replaced
by an empty document, and `cfc` replaces its output file with whatever it was asked to write: so
where the target exists, `cfc plan` is asked first (unless the answer is known), and where it does
not, the run is made at once and a document that turns out to hold no file is removed again. A
save to a new file thus scans the project, and searches it for a content filter, once. The exception carries the selected
folders that stand for no file (those `cfc` reports as `ignored`, or, in the fallback, those
without a file in the plan), and the notification names them.

Where `cfc` says that an ignore file above the root hides every entry of it (the warning
`ignored_from_above`, which a plan and a run of a `cfc` after 0.6.0 give; a plan of 0.6.0 has no
warnings, which reads as none), the exception carries those ignore files as well and the
notification names them. The plugin roots a run at the repository, so it does not bring that case
about itself; it words it when a `cfc` reports it.

The pattern `.git` that is always ignored by default belongs to the fallback as well: 0.6.0 lists
`.git`, later versions never do.

### The changed files, and a budget of tokens

Two abilities of `cfc` 0.8.0 have no fallback: the plugin implements none of `cfc`'s logic, so it
neither asks git what has changed nor counts tokens to choose files. What it does is offer them
where the `cfc` in use has them, and say so where it has not.

- **`changed`.** The two actions on the changed files make a request with `ChangedFiles` (a
  revision to tell the changes from, or none; with the diff, or without), which `CfcArguments`
  writes as `--changed`, `--since=` and `--diff`. **The scope is the root, not the selection**
  (`ContextScopes.ofRootOf`): "what have I changed" means the work at hand, wherever in it the
  file is that happens to be open, and an action that gave another answer in every editor would
  have to be explained. The root is chosen as for a selection, so the paths and the ignore files
  are those of every other document of that project; with nothing selected it is the directory of
  the project. The tree is left to `cfc`, whose default for such a run is the tree of the changed
  files.
- **A document of the changes is worth having without a file.** Elsewhere a document without the
  content of any file is not produced. A run of the changed files whose every change is a deleted
  file (or a binary one, or one that did not fit the budget) still says what has changed, in its
  list of the changes and in the diff. For such a run "nothing" is a run that lists no file at
  all, and the notification then says that nothing has changed, and since when.
- **The branch that is suggested** for "since a branch" is read from the files of the repository
  (`BaseBranch`: what `origin/HEAD` points to, else a local `main` or `master`), as the repository
  itself is found: without the IDE's version control plugin, which is an optional one and would
  be a dependency, and without running git. It fills a text field; what a revision is, git says
  when the run is made. A text that begins with `-` is refused by the dialog and again by `cfc`,
  and is written as the value of its option like every other (`--since=…`).
- **`token_budget`.** The budget is a setting of the application, not a filter: it is a limit that
  holds for every document, so `ContextRequestResolver` adds it to every request (for a `cfc` that
  keeps one), next to the patterns that are always ignored, and `CfcArguments` writes
  `--token-budget=`. Which files are taken is `cfc`'s rule, and its document. What was left out
  comes back as `skipped.reason` `over_budget`; `CfcJson` counts those files while it reads the
  stream, over all of them and whatever the caller keeps, so the number a notification says is
  exact for a project of any size. A notification says the number and not the names (they may be
  most of a project); the preview of the tool window lists them. With a budget `cfc plan` reads
  the files, as only that tells which fit: a preview then costs what the run costs, and says
  exactly what the run will say.
- **A `cfc` that cannot is told when it is asked, not by a greyed-out entry.** The actions on the
  changed files stay enabled with an older `cfc` of the user's own: called, they say that they
  need a newer one, with the way to the settings (`LlmContextService.changesAvailable`, from what
  `CfcService.knownCapabilities` knows without waiting for a process; a `cfc` that has not
  answered yet is asked by the run, which says the same). An entry that is disabled explains
  nothing in a menu. The field of the budget in the settings is disabled, with a line that says
  why, once the `cfc` in use has answered (the page asks it in the background), and after
  **Test** for the `cfc` that was tested.
- **Git is started only in a trusted project.** For `--changed`, `cfc` runs git, and git runs the
  filters the repository configures (as `git status` does there): programs a repository names. So
  `ProjectTrust` is asked three times: the actions are disabled in a project that is not trusted
  and say why, a call that arrives all the same is answered with a notification before anything
  is read or asked, and `LlmContextService` makes no run with `ChangedFiles` there, whoever asks.
  Every other run of the plugin starts no program but `cfc`.
- **Every other run is made in a project that is not trusted as well, and keeps to it; a `cfc`
  that cannot is not run there.** Copy, Save, Preview and Count start `cfc` and nothing else, so
  they are not withheld. But `cfc` reads a symbolic link to a file wherever it leads, and a
  project that is not trusted may hold one that leads to a file of the user's. So
  `ContextRequestResolver` asks for `keepToProject` for every request in such a project,
  `ContextGenerator` carries it into every run of the request (also the plan that only resolves
  folders), and `CfcArguments` writes the option. The ability came with `cfc` 0.9.0
  (`CfcCapabilities.keepToProject`, `keep_to_project`): its name and that version are constants
  in `CfcCapabilities`, the name of the option is one in `CfcArguments`. The root of such a run
  is the one of every other run (the folder that was chosen): `cfc` applies the ignore files
  above it all the same. (The global gitignore of the user and `.git/info/exclude` apply to such
  a run from `cfc` 0.10.0 on; 0.9.0 reads neither there. That is `cfc`'s rule, and the plugin
  does nothing for it but start `cfc` with the environment of the user.) A `cfc` without the ability (one of the user's own, from before 0.9.0)
  would read such a link and does not know the option, so, as the documentation of `cfc` asks of
  an editor integration, it is not run on such a project at all: the resolver answers
  `CannotKeepToProject` first, before it looks at the selection, and for every request alike.
  Every run of the plugin is of a request the resolver made, so there is none that is made in a
  project that is not trusted without the option. `LlmContextService` then shows one notification
  (the version in use, the version it takes) with two actions: the settings, where clearing the
  path brings the bundled `cfc` back, and "Trust Project…" (`UserPrompts.manageTrust`). That one
  runs the action of the platform that asks for the trust, by its id (`ShowTrustProjectDialog`):
  the dialog behind it (`TrustedProjectsDialog`) is internal API in recent IDEs, and the plugin
  neither asks the question in words of its own nor trusts a project itself. The action is told
  the project by a component that names it and nothing else, not by whatever window has the
  focus, which may belong to another project; if the action is not there for the project all the
  same, that is logged. Either action expires the notification. In an IDE without that action
  the notification offers the settings only. Nothing is planned, copied or written.
- **Reading a repository that may have been prepared.** `BaseBranch` reads regular files only and
  follows no link to one (a ref that is a FIFO would block for ever), reads a bounded part of
  each (the first line within 4 KiB; `packed-refs` up to 32 MiB), suggests a name only if
  `git check-ref-format` would take it for a branch, and has 500 ms for all of it.
- **With a budget, a count is the count of what Copy gives.** Count Tokens measures the document
  of the files that fit, not the whole selection; the summary begins with "Counted within the budget
  of 100k" and how many files were left out, so the number is not read as the size of the project.
  It begins with it because the line is cut off at its end where the tool window is narrow; its
  tooltip says all of it.
  After `output_too_large` no estimate is asked for where there is a budget: its plan would read
  every file again, without progress, for one number.

### Bounded memory

- **Standard output is a stream.** `PlatformProcessRunner` does not collect it: the handler's
  reader thread puts what it reads into a bounded pipe (`ChunkPipe`), and `CfcJson` reads the JSON
  from it with Gson's `JsonReader` while the process writes. If the reader falls behind, the
  process waits. A file entry is read, offered to the caller's `FileFilter` and dropped unless
  kept: expanding a folder keeps paths below that folder, a preview keeps the first 20,000
  entries, a copy or save keeps the skipped ones. Fields the schema does not describe are skipped
  unread.
- **Sizes are said in one unit system**, powers of 1024 (`8 MiB`), which is how `cfc` counts and how
  the settings are typed (`8M`); `Presentation.size` is the one place that words a size.
- **Limits.** The answer of `version` is read up to 64 KiB, which also bounds what a configured
  path that is no `cfc` can make the plugin read (the process is then ended). A document for the
  clipboard is never asked for beyond 32 MiB (`--max-output`), whatever the setting, and its field
  is read with a limit derived from that. A line of standard error is cut at 64 KiB.
- **The clipboard.** The document is wrapped off the UI thread; the one call that hands it to the
  IDE's clipboard runs on the UI thread, where its listeners expect it. In a headless IDE that call
  took under 3 ms for 32 MiB; converting 32 MiB for the system clipboard (which the toolkit does
  inside that call) took about 60 ms on the development machine. It was not measured against a
  real system clipboard.

### What the user is told, and how much

- **A notification is small.** It shows a title of some thirty characters and a body of two lines;
  what is longer is cut off. `CfcNotifier` therefore says the essence first and names at most two
  things and a count (`a, b, +3 more`), each shortened in its middle if it is long
  (`~/…/project/target`: where a path begins, and whole names of its end); a file name goes into the body, not the title; what needs
  more room is an action of the notification, or in the README. A test holds the texts of the
  bundle to these lengths.
- **A tool window is narrow.** What can be done is a toolbar that never scrolls away. The form
  shows what is used every time (the source, the extensions, the ignore files); the other filters
  and the layout of the document are sections that are folded until they are opened, and the
  project remembers which are open. A folded section says in its title how many of its values are
  set to something else than the default ("More filters (2)"), so that a filter at work is not out
  of sight; the sections do not open themselves instead, as a form that rearranges itself is harder
  to use than one that says what it holds. The layout stays in the tool window and did not move to the
  settings: it is already a choice per project that starts from the defaults of the settings, and
  a second place for it would be a second truth. The form takes the height it needs, up to a share
  of the window, and the table of files takes the rest. A cell of the table says little (a path
  from the root, a status of a word or two) and its tooltip says the rest.
- **Somebody else's text is text.** The name of a file, of a folder or of a branch, and what
  `cfc` (or a program that was taken for it) said, are chosen by whoever made the repository, and
  shown to a person who is to believe what they read. Three rules, each kept in one place:
  - *Every character is in view.* `Presentation.visible` writes what does not show, or makes a
    text show as another one, as its escape (`\n`, `\u202E`, `\u{E0041}`), character by character
    and not place by place of the `String` (a tag character lies beyond U+FFFF); a joiner stays
    between two characters that show, where a script or an emoji needs it. Which characters those
    are is one rule, `ForeignText.isUnseen`, which `BaseBranch` goes by as well when it decides what to
    suggest. Every function of `Presentation` that hands out such a text applies it, and `brief`
    applies it before it cuts (and cuts no surrogate pair in two).
  - *No component takes it for HTML.* Swing renders a text that begins with `<html>`, and loads
    the pictures it names. The plugin makes its labels and cell renderers in `ui/PlainText.kt`
    only (`plainLabel()`, `PlainTableCellRenderer`), where they are told not to; a component the
    UI DSL makes and that is given such a text (the source "handed over") is told by `plainText()`,
    the one place that names the client property.
  - *Where a place is HTML, it is escaped.* A notification, and every tooltip (the IDE reads a
    tooltip as HTML whatever it begins with): `Presentation.html` and `Presentation.tooltip`.
  - *The rules are kept by tests.* `ForeignTextRuleTest` reads the sources: a component that can
    render HTML is made in `ui/PlainText.kt` only, HTML is written around a text and escaped in
    `Presentation` only, a tooltip, a validation message and a text of the UI DSL is a text of
    the bundle as it is or filled in by `Presentation`, and a text of the progress (which the IDE
    shows in components of its own) begins with words of the plugin.
    `ForeignTextInComponentsTest` shows hostile texts in every such component.
- **One wording.** A status, a reason, a size and a path are worded in `Presentation`, in a long
  form and, where a list or a column needs it, a short one.
- **Paths are shown as the platform writes them and compared as `cfc` names them.** `cfc` writes
  `path` and `display_path` (and the paths in a document) with the separators of the system it runs
  on, so on Windows a document and a notification say `project\src\main.rs`; what the plugin shows
  of its own (a path from the root in the table, a folder without files) is written the same way,
  and a home directory is `~` only on Unix. Nothing is ever compared in that form: a selection, the
  files below a folder and the rows of the table go by `relative_path`, which has `/` between its
  names on every system. Where a shown path is taken apart (its last name, its middle left out),
  either separator is read.

### Threading: coroutines

The platform's current guidance for 2024.1 and later is coroutines; `Task.Backgroundable` and
`ProgressIndicator` are the older API. So:

- `LlmContextService` is a project service with an injected `CoroutineScope`. Every operation is a
  coroutine that `BackgroundProgress` wraps in `withBackgroundProgress(project, title, cancellable
  = true)`. The `--progress` events of `cfc` (which arrive on the thread that reads its output,
  faster than anybody can read) go through a conflated channel to one coroutine that shows the
  latest: the scan as a step without a known end, then "file _n_ of _m_" as the fraction.
- Nothing blocks the UI thread: the process and the search for the repository run on
  `Dispatchers.IO`, the answer is parsed on a background thread, the virtual file system is read in
  `readAction { }`, the clipboard and the form are touched on `Dispatchers.EDT`. The actions update
  on a background thread (`ActionUpdateThread.BGT`).
- **Everything that takes time is inside the task**, where it shows and can be cancelled: also
  resolving a request, which asks the executable what it can do the first time (a custom one may
  be slow to answer). The answer is asked for once and travels with the request
  (`ContextRequest.capabilities`): the root was chosen for that `cfc`, and the run is made for it.
- **One run at a time per project.** The service takes the turn on the caller's thread before it
  launches anything; a request while a run is under way is refused with a notification.

### Cancellation

Cancellation is coroutine cancellation (the cross of the progress indicator cancels the task's
job). `PlatformProcessRunner` catches it, asks the process to end, and **waits for the process**
before the cancellation travels on. The same is done to a process whose output turned out not to
be what was expected.

- **The standard input is not touched.** A selection may still be on its way to a process that does
  not read it; closing or flushing that stream waits for the write, and the request to end would
  never be made. (`ProcessHandler.destroyProcess` flushes first, so it is not used.) The write
  fails and ends when the process is gone.
- **On Unix** the process is sent SIGTERM directly, which `cfc` answers by ending cleanly with exit
  code 130: no partial output, no temporary file.
- **On Windows** the JDK could only end a process outright, so `KillableProcessHandler` is asked: it
  delivers Ctrl-C, which `cfc` answers the same way, if the process has a console the platform can
  attach to; if not, the platform ends the process outright. This path could not be exercised on
  the development machine; the tests on Windows accept either outcome and assert the result.
- **No wait is without a limit.** A process that has not ended after ten seconds is killed (with
  what it started, which may hold its pipes open); the wait after the kill is five seconds, then
  there is a warning in the log and no further waiting. A process that has written its whole
  answer and does not exit is given the same ten seconds.
- **A process has ended when it has exited**, not when its output has. The two differ where it
  started another that outlives it and holds its pipes open (`cfc` starts none; a script standing
  in for it may). Once the process has exited, the end of its output is waited for two seconds and
  no more, and after the run nothing that is still written is listened to.
- **Tidying up.** If a process whose run was to be ended exited with anything but 130 or 0 (it was
  killed, or it had died by itself before it could be asked), it could not tidy up, and the plugin
  removes the temporary file `cfc` documents (`.<name>.<pid>.<n>.tmp`
  beside the output file), which with the process id is known to be the file of that process.
- **A cancellation that comes as `cfc` finishes** stays a cancellation: a cancelled coroutine cannot
  be handed a result (a value returned to it becomes the `CancellationException` again where it
  resumes), and the user who cancelled is not told of a success. What `cfc` completed is kept: if
  it exited with 0 it has written its whole output file, and nothing is removed.

So on every system a cancelled save leaves the earlier file untouched and no temporary file; only
the way there differs.

### JSON: Gson, as a stream

`cfc` promises that within a schema version fields and enumeration values are only added. The
reader takes the fields it knows and skips the rest; unknown enumeration values become "something
else" (`SkipReason.OTHER`, `CfcErrorKind.UNKNOWN`, a progress event that is skipped). A field the
schema promises that is missing or of another type is a `CfcProtocolException` that names it.

Gson was chosen over kotlinx.serialization because every IDE ships it as part of the platform, and
because it needs no compiler plugin: code generated by the serialization plugin of the Kotlin
version the plugin is built with would have to match the serialization runtime of every IDE from
2025.1 on, which the IDE dictates. Gson's streaming and tree API have been stable for a decade.
Data classes are not filled by reflection (which would ignore Kotlin's nullability); the mapping
is explicit.

### The bundled binary

A plugin is installed as a directory, so the binaries lie beside `lib/` as files
(`bin/<target>/cfc`) and can be run where they are; nothing has to be unpacked from a jar. The
plugin finds that directory from the jar its own classes were loaded from (the API of the plugin
manager that would name it is internal in recent IDEs). The zip keeps the executable bit, but the
plugin does not rely on it: `BundledBinaryInstaller` sets it if it is missing, and if it cannot (a
read-only plugin directory) copies the binary once to
`<IDE system directory>/cfc-intellij/<cfc version>/<target>/`, a location that is stable for a
version; copies of other versions are removed. `CfcBinaryVerifier` then asks `cfc version --json`
and requires schema version 1 and the features every invocation relies on. The answer is cached
until the path in the settings or the file changes; a failure is not cached.

Which target a platform gets is decided over the bundle manifest: the exact operating system and
processor, and for Windows on arm64 the x64 binary, which its emulation runs.

Every way this can go wrong is a `BinaryProblem` value (unsupported platform, bundle missing,
custom path not found, incompatible schema, …), worded in one place and shown with a link to the
settings.

### Platform versions

- `sinceBuild` is 251 (2025.1) and the plugin is compiled against 2025.1, so an API that 2025.1
  lacks does not compile. `untilBuild` is open; the Plugin Verifier checks newer IDEs.
- The plugin runs on the Kotlin standard library of the IDE, which is 2.1 in 2025.1. The code is
  therefore compiled with language and API version 2.1, by Kotlin 2.4, the last compiler that still
  supports it. Raising `sinceBuild` to 253 would lift that restriction.
- The declared dependencies are `com.intellij.modules.platform` and `com.intellij.modules.lang`
  (the language-independent part of the platform, which holds the Project view the tool window
  reads the selection of). Both are in every IDE that is built on the platform.
- **Stable API only.** `verifyPlugin` fails not only on incompatibilities but on any use of API that
  is internal, experimental, deprecated or scheduled for removal, against 2025.1, 2025.3, 2026.3 and
  PyCharm 2026.3 (an IDE without the Java plugin). This is why progress is reported through
  `reportSequentialProgress` (the raw reporter is experimental) and why the compiler is told not to
  copy the default methods of platform interfaces into the plugin's classes (`jvmDefault`).

## Tests

| Kind        | What                                                                                                   |
| ----------- | ------------------------------------------------------------------------------------------------------ |
| Unit        | Arguments from options; JSON and progress parsing of outputs captured from a real `cfc` (`src/test/fixtures/capture.sh` regenerates them; `--changes` those of the changed files and of a budget, from a repository it makes with git), as a stream with filters and limits, plus what a later `cfc` may add; the branch that is suggested, from repositories laid out on disk; binary resolution per OS and architecture; the executor, verifier and cache against a fake process; roots and scopes; the use cases with and without each ability of `cfc`; the layering; the message bundle. |
| Integration | The client against a real `cfc` (the bundled one, or the one `CFC_TEST_BINARY` names: a build with the later abilities runs the tests of that branch, which are skipped otherwise) on a temporary project: plan, concat, a selection on standard input, a project below the root of its repository, one file without the tree of its root, an ignored folder, the changed files of a repository made with the git of the machine (skipped where there is none), a budget of tokens, too large, usage and other errors, a program that writes without end, cancellation (no temporary file left; on Unix, not by killing). |
| Platform    | In a light IDE, with the plugin loaded from a sandbox laid out as an installation: the registrations of `plugin.xml`, when the actions are enabled, the settings and their persistence, the form and the settings page, and the service from a selection to the clipboard and the notifications (several roots, nothing to embed, one run at a time, the changed files, a budget, and a `cfc` that says of itself that it can do neither), with the bundled `cfc` found beside the plugin's jar. |
