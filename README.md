# CFC LLM Context

[![JetBrains Marketplace](https://img.shields.io/jetbrains/plugin/v/37120-cfc-llm-context?label=JetBrains%20Marketplace)](https://plugins.jetbrains.com/plugin/37120-cfc-llm-context)

A plugin for JetBrains IDEs that turns files and folders of a project into **one document for a
language model**: a header, the directory tree and the files, as plain text, Markdown or XML.

The work is done by [`cfc`](https://github.com/src-dbgr/context-file-concat) (Context File
Concatenator), a command-line tool that ships with the plugin. The plugin runs `cfc` as a process
and implements none of its logic: which files are taken, how they are decoded and what a document
looks like is decided by `cfc`, in the IDE exactly as at a shell.

The same for Visual Studio Code is the extension
[CFC LLM Context](https://marketplace.visualstudio.com/items?itemName=src-dbgr.cfc-llm-context)
([source](https://github.com/src-dbgr/cfc-vscode)), which runs the same `cfc`.

| Copy a selection | What was copied | Narrow it down first |
| --- | --- | --- |
| ![Copy as LLM Context in the context menu of the Project view](docs/screenshots/context-menu.png) | ![The notification after copying: files, size and tokens](docs/screenshots/notification.png) | ![The LLM Context tool window with a preview of the files](docs/screenshots/tool-window.png) |

## What it does

### In the context menu of the Project view

Select any files and folders, then:

- **Copy as LLM Context** puts the document on the clipboard. Its shortcut is
  **Ctrl+Alt+Shift+Z** (Windows, Linux) and **⌥⇧⌘Z** (macOS). Like every action on files it acts
  on what has the focus: the selection of the Project view, or the file of the editor you are in.
  (The combination is free in the default keymaps of the IDEs the plugin was checked against; you
  can change it under Settings | Keymap, where "Save LLM Context As…" can be given one as well.)
- **Save LLM Context As…** asks for a file and writes the document there. The file is only ever
  replaced by a complete document. The dialog opens in your home directory, outside the project: a
  document that is saved into the project would be embedded by the next run.

- **Copy Changed Files as LLM Context** copies what you have changed: the files that differ from
  the last commit, staged or not, and the new files git does not ignore. It does not act on the
  selection but on the whole of what the selection belongs to (the project, or the repository in
  it; see [Where a document is taken from](#where-a-document-is-taken-from)), so it is the same
  wherever you call it, and it is in the context menu of the editor as well. The document lists
  the changes (added, modified, renamed, deleted, untracked) before the files as they are now;
  with **Show the diff when copying changed files** in the settings it also holds the unified
  diff. A deleted file is named and has no content.
- **Copy Changes Since… as LLM Context** asks for a branch, a tag or a commit, and
  copies what the work has changed since it left that revision (as `git diff main...` tells it),
  with what is not committed yet on top: what a review of the branch looks at. The dialog suggests
  the default branch of the repository (the one `origin/HEAD` names, else `main` or `master`).

The two need git on the `PATH` (2.30 or newer) and a `cfc` that can tell changed files (0.8.0 or
newer; the bundled `cfc` is new enough). With an older `cfc` of your own they say so when they
are called, and lead to the settings. They have no shortcut of their own; give them one under
Settings | Keymap. The notification names what was copied ("Changes in backend since main") and
lists deleted files apart from skipped ones. The directory tree of such a document shows the
changed files and the folders that lead to them, not the project.

**These two actions run git, and git runs the filters of the repository.** To tell what has
changed, `cfc` starts `git`, which runs the clean and process filters the repository configures
(`filter.<name>.clean`, `.process`; git-lfs is one), as every `git status` in that repository
does. So the actions are disabled in a project you have not trusted (the IDE's safe mode), and
say why. No other action of the plugin starts git.

**In a project you have not trusted, the other actions still work, and they read nothing
outside of the project.** Copy, Save, Preview and Count Tokens start nothing but `cfc`, so they
are there in safe mode as well. Left to itself, `cfc` reads a symbolic link to a file wherever it
leads: a link in the project that points to a file of yours outside of it
(`notes.txt -> ~/.ssh/config`) would be embedded like any other file, and the document would
hold that file. So every run in a project that is not trusted is told to keep to its project
(`--keep-to-project`): such a link is reported as skipped ("link out of the project") and not
read, and the ignore files of the repository apply as ever. That takes `cfc` 0.9.0 or newer; the
bundled `cfc` is new enough. From `cfc` 0.10.0 on (the bundled one as well) such a run also
applies your global gitignore and `.git/info/exclude`, as a run in a trusted project does; with
0.9.0 it reads neither, so what you hide everywhere (`.env`) is embedded there. **An older `cfc` of your own is not run in a project that is not
trusted**: it cannot keep to the project. Copy, Save, Preview and Count Tokens then do nothing
and say so, with the version in use and the version it takes. Clear the path to `cfc` in the
settings to use the bundled one, or trust the project.

Names of files, and whatever else comes from a repository or from `cfc`, are shown as text
everywhere: never as HTML, and with characters that do not show (a line end, a change of the
writing direction, a character of no width) written out, as in `invoice\u202Efdp.exe`.

Afterwards a notification tells how many files, bytes and tokens (`cl100k_base`) the document has
and which files were skipped, and why (binary, too large, unreadable).

With a **token budget** in the settings (say `100k`) a document never has more tokens than that:
`cfc` takes the files that fit, the ones that introduce the project first (its README, its
manifests), then those nearest to the root and the smaller ones, and files a tool has written
(lock files, minified code, generated code) last. The notification says how many files were left
out ("12 files left out to fit 100k tokens") and offers **Narrow in LLM Context**; a **Preview**
there lists every file with its status (`skipped: over budget`). The directory tree of a document
with a budget shows the files of the document only, not the project: a tree of the project would
take its tokens from the files. If the header, the tree and (for
the changed files) the list of changes and the diff alone take more than the budget, nothing is
copied and the notification says how many tokens they take.

A document larger than the configured maximum (8 MiB by default) is not copied to the clipboard.
The notification says about how large it would be and offers **Save to File Instead…** (a file
has no limit), **Narrow in LLM Context** (the tool window opens with exactly the
files and folders of that document as its source, for filters; if the tool window asked for the
document itself, it is shown as it is) and **Configure…**. Sizes are shown in the units the settings are
typed in everywhere: `8M` in a field is 8 MiB in a message.

### In the tool window "LLM Context"

From top to bottom:

- **A toolbar**, always in view: **Preview**, **Count Tokens**, **Copy**, **Save…**.
  - **Preview** runs `cfc plan` and lists the files, with the estimated size of the document.
  - **Count Tokens** runs the generation without writing the document and tells its exact size and
    token count.
  - **Copy** and **Save…** as in the context menu, with the filters of the form.
- **Source:** a directory, or whatever is selected in the Project view at the moment (see
  [Where a document is taken from](#where-a-document-is-taken-from)).
- **Extensions** and **Respect .gitignore**: the two filters that are used most.
- **More filters** (folded until you open it): include and ignore patterns (gitignore syntax), name
  contains, content contains (with or without case), the largest file. Lists are separated by
  commas; a comma that belongs to a pattern is written `\,`.
- **Document** (folded as well): format (plain text, Markdown, XML), directory tree, header. These
  are the project's own choice; a project that never set them uses the defaults of the settings.
- **The files**, in a table that takes the rest of the window: the path from the root of the run
  (the full path is in the tooltip), `embedded` or `skipped: …` with the reason (in full in the
  tooltip), and the size. Above it, one line of summary. (Of a very large project the table lists
  the first 20,000 files; the counts are those of all.)

The form, and which of its sections are open, is remembered per project (in the workspace file,
so it is not shared with the team).

### Settings (Settings | Tools | cfc)

- **Path to cfc:** a `cfc` executable of your own; empty means the bundled one. **Test** asks it
  for its version.
- **Defaults:** the format, the largest clipboard document, whether `.gitignore` is respected,
  whether the directory tree is included, and patterns that are always ignored.
- **Token budget:** the most tokens a document may have, as in `100k` or `1M` (thousands and
  millions); empty for no budget. It holds for every document: Copy and Save of the context menu
  and of the tool window, Preview and Count Tokens. (With a budget a preview reads the files, as
  only that tells which fit; it then says the exact size and token count. Count Tokens counts
  the document Copy would give, so its number is within the budget, and the summary says so and
  how many files were left out.) The field is disabled
  while the `cfc` in use keeps no budget (one of your own from before 0.8.0); what was typed is
  kept for a `cfc` that does.
- **Show the diff when copying changed files:** off by default; the document then holds the
  changed files as they are now and the list of what became of each.

The context menu actions run with these defaults and without filters: what is selected is what is
embedded. A project whose tool window was never used starts from them as well.

## Where a document is taken from

`cfc` scans one directory, its root. The root decides what is scanned, what the paths in the
document begin with, and, depending on the `cfc`, which ignore files apply. The plugin chooses it
so that the ignore files of your repository always apply and nothing outside your project is
scanned without need. What that takes depends on the `cfc` in use:

- **A `cfc` that applies the ignore files above its root** (it says so: `ignore_files_above`;
  versions after 0.6.0). **The root is the project**: the directory of the project, or the content
  root, that holds the selection (the outermost of them, if one lies in another). Nothing outside the project
  is scanned, the paths begin with the name of the project, and what `repo/.gitignore` names is
  left out also when the project is `repo/backend`, because `cfc` reads the ignore files up to the
  root of the repository itself. A repository *inside* the project (a nested clone) is a root of
  its own.
- **A `cfc` that reads ignore files from its root downwards only** (0.6.0, if you set the path of
  one in the settings; the bundled `cfc` is newer). **The root
  is the root of the repository** (the nearest directory upwards with a `.git`), also when the
  project is a folder below it, and also when you select a single folder: only so do the ignore
  files of the repository apply (`.env`, `target/`, keys are not embedded). The paths in the
  document then begin with the name of the repository.
  - **Not the home directory.** A repository that is, or holds, your home directory (dotfiles kept
    in git) is never the root: a run from there would scan your home directory for a project
    somewhere inside it. The root is then the project, and **with this `cfc` the ignore files above
    the project do not apply** in that setup. A newer `cfc` has no such gap.
- **Outside of the project** (a file of a library, say) the root is the repository that holds the
  selection (never the home directory), else the selected folder itself, or the folder of the
  selected files.
- **A selection has one root.** A selection across two repositories, two content roots, or a
  project and a folder outside of it, is refused with a message that names the roots: a root that
  held all of it would be a directory nobody chose.
- **Directory mode of the tool window.** The directory may be absolute or relative to the directory
  of the project; empty means the directory of the project. With a `cfc` that applies the ignore
  files above its root, the directory is the root: the document has its tree and its name. With the
  other kind, a directory in a repository is run from the repository and restricted to the
  directory (within the limit of the home directory, as above).
- **An ignore file above the project that hides everything** (a `.gitignore` with `*` in a home
  directory that is a repository) leaves nothing to embed. A `cfc` that reads those files says
  which file it is, and the notification names it.

What follows where the root is larger than what you selected:

- **The directory tree.** A document of a whole repository or directory has the tree of it, if the
  tree is switched on. For a part of the root that would be the wrong tree: one small file would
  carry the listing of a whole repository. So a document of a selection has the tree of **what is
  embedded** (the files of the document and the folders that lead to them) if the `cfc` in use can
  restrict its tree (`--tree selection`, in versions after 0.6.0, as the bundled one), and **no
  tree** with a `cfc` that cannot.
- **Folders are embedded as `cfc` sees them**: ignore files and "always ignore" respected. A folder
  that an ignore file or a pattern hides therefore holds nothing for a document. A `cfc` after
  0.6.0 reports such a folder as skipped ("an ignored folder"); with 0.6.0 it is silently empty
  beside other folders. Selected alone, it is named in the "No file to embed" notification either
  way.
- **A file that is selected by name is embedded even if an ignore file or "always ignore" names
  it**: you asked for it. This is the one difference between selecting a folder and selecting the
  files in it.
- **No file, no document.** If nothing of what is selected passes the filters and the ignore
  files, nothing is copied and nothing is written; the clipboard and an earlier file stay as they
  are, and a notification says so.

### Always ignore

The patterns of the settings are ignored in every scan, on top of the ignore files and of the
ignore patterns of the tool window: what they match is not embedded with a folder and not shown in
the tree. They do not apply to a file that is selected by name (see above).

The default is `.git`: the data of a repository is never context, and `cfc` 0.6.0 lists it like
any hidden directory. Later versions never list `.git`, `.hg`, `.svn` or `.jj`; with them the
default is redundant and harmless. It stays for as long as a `cfc` that needs it may be in use.

### Limits

- **One run at a time per project.** While a document is being generated, a second request is
  refused with a notification; the first can be cancelled at its progress indicator.
- **Cancelling** a run asks `cfc` to end, which it does cleanly: no partial document, no temporary file.
- **The clipboard** takes documents up to the configured maximum, and never more than 32 MiB
  (also if the setting is empty): a document for the clipboard is held in memory. Larger documents
  go to a file.

## Install

- **From [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37120-cfc-llm-context)**:
  **Settings | Plugins | Marketplace**, search for "CFC LLM Context", **Install**.
- **From a zip**: take `cfc-intellij-<version>-signed.zip` from the
  [releases on GitHub](https://github.com/src-dbgr/cfc-intellij/releases) (or build one, see below),
  then **Settings | Plugins | ⚙ | Install Plugin from Disk…**, choose the zip, and restart the IDE
  if it asks to.

## Compatibility

|                    |                                                                                    |
| ------------------ | ---------------------------------------------------------------------------------- |
| IDEs               | every IDE based on the IntelliJ Platform: it depends on `com.intellij.modules.platform` and `com.intellij.modules.lang` (the language-independent part that holds the Project view), on no language and no product |
| IDE versions       | 2025.1 (build 251) and later; no upper bound                                       |
| Bundled `cfc`      | the release [`gradle/cfc-binaries.properties`](gradle/cfc-binaries.properties) pins, for macOS arm64 and x64, Windows x64 (also used on Windows arm64, through its emulation), Linux x64 (static, musl) |
| Other platforms    | set the path of a `cfc` you installed (`cargo install`, or a release archive) in the settings; the plugin says so when it finds no bundled binary, e.g. on Linux arm64 |
| Custom `cfc`       | any `cfc` that writes JSON schema version 1 and has the features `files_from`, `progress`, `include_document`; the plugin asks `cfc version --json` and reports what does not fit |

## Building

Needs a JDK 21 (Gradle downloads one if none is installed) and a network connection for the first
build. Gradle comes with the wrapper.

```sh
./gradlew buildPlugin    # build/distributions/cfc-intellij-<version>.zip
./gradlew runIde         # the IDE the plugin is compiled against, with the plugin, in a sandbox
```

Everything else (the tests, the checks of the workflow, the Plugin Verifier, an IDE installed
here) is in [`CONTRIBUTING.md`](CONTRIBUTING.md).

## How `cfc` is bundled and verified

- **Pinned.** [`gradle/cfc-binaries.properties`](gradle/cfc-binaries.properties) names the `cfc`
  version and, for each platform, the release archive with its SHA-256, taken from the `SHA256SUMS`
  of the [release](https://github.com/src-dbgr/context-file-concat/releases). It is the single
  source of truth: the build downloads by it, and the plugin learns from a resource generated from
  it which version it bundles and for which platforms. Neither the code nor this document names a
  version.
- **Verified at build time.** `downloadCfcArchives` downloads the archives into `build/cfc/archives`
  and compares each with its pinned checksum; an archive that does not match fails the build and
  is discarded. An archive that is already there and matches is not downloaded again.
- **Only what is needed.** `extractCfcBinaries` takes `cfc` (or `cfc.exe`) and the two license
  files out of each archive. The plugin zip then holds, beside `lib/`:

  ```text
  cfc-intellij/bin/<target>/cfc[.exe]
  cfc-intellij/bin/<target>/LICENSE
  cfc-intellij/bin/<target>/cl100k_base.vocab.LICENSE
  ```

- **Resolved at run time.** The plugin picks the folder for the operating system and processor it
  runs on. The binary is a file on disk and is run where it lies; if its executable bit got lost on
  the way it is set, and if that is not possible (a plugin directory the user may not write) the
  binary is copied once to `<IDE system directory>/cfc-intellij/<cfc version>/<target>/` and run
  from there.
- **Verified at run time.** Before its first use (and again when the file changes) the executable
  is asked `cfc version --json`. It is used only if it writes schema version 1 and has the
  features the plugin relies on; otherwise the plugin says what is wrong and points to the settings.

To bundle another `cfc` release, change the version and the checksums in
`gradle/cfc-binaries.properties`, and nothing else. (`./gradlew check` then also compares the
license texts in [`licenses/`](licenses/README.md) with those of the new archives.)

What the plugin asks of `cfc` follows from what the `cfc` in use says it can do
(`features` of `cfc version --json`), not from its version: a newer `cfc`, bundled or your own, is
used to its abilities, and an older one through fallbacks. Two abilities matter beyond those the
plugin requires: `directories_in_files` (selected folders are handed to `cfc` as they are, in one
run) and `tree_selection` (a selection gets its own tree). Two have no fallback, as the plugin
does not do the work of `cfc`: without `changed` the actions on the changed files say that they
need a newer `cfc`, and without `token_budget` no budget is applied. And without `keep_to_project`
a `cfc` is not run in a project that is not trusted (above). The tests run against either kind:
`CFC_TEST_BINARY` set to a `cfc` built from its repository runs the branches the bundled one
does not reach.

### Supply chain

- The `cfc` archives are pinned by SHA-256 (above).
- The Gradle distribution is pinned by SHA-256 (`gradle/wrapper/gradle-wrapper.properties`).
- The GitHub Actions of the workflow are pinned by commit.
- The Gradle dependencies are **not** pinned by a `verification-metadata.xml`: the IDE
  distributions the build compiles and verifies against are different artifacts on every operating
  system, so metadata written on one system fails the build on the others, and would have to be
  regenerated on three systems for every change of a version.

## Documentation

- [`docs/architecture.md`](docs/architecture.md): the layers and the decisions behind them.
- [`CHANGELOG.md`](CHANGELOG.md)
- [`docs/cli.md` of cfc](https://github.com/src-dbgr/context-file-concat/blob/main/docs/cli.md): the
  interface the plugin talks to.
- [`CONTRIBUTING.md`](CONTRIBUTING.md): how to build, test and propose a change.
- [`SECURITY.md`](SECURITY.md): how to report a vulnerability, privately.

## License

[MIT](LICENSE). The bundled `cfc` is MIT as well; its license and the one of the `cl100k_base`
vocabulary it contains are in [`licenses/`](licenses/README.md) and beside each bundled binary.
