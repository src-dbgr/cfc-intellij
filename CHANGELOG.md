# Changelog

All notable changes to the cfc plugin for JetBrains IDEs are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), the versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.2.3] - 2026-12-10

### Security

- What a `cfc` of your own says its version is, is written out like any other text that is not
  the plugin's, where **Test** on the settings page shows it: a character that does not show, or
  turns the direction of writing, reads as its escape (`\u202E`), and a long one is cut short.
  It was shown as text and never as HTML before, but with such characters as they were.

### Changed

- Bundles `cfc` 0.10.0. In a project that is not trusted, a run now respects your global
  gitignore and `.git/info/exclude`: until now it read neither there, so what you hide everywhere
  (`.env`, the files of an editor) was listed and embedded in the document of exactly the
  projects you trust least. Such a document can hold fewer files than before, never more. Where
  the global gitignore is, is taken from your own configuration alone; the project has no say in
  it. Trusted projects are not affected: they applied both all along. With a `cfc` of your own
  this takes 0.10.0 or newer.

## [0.2.2] - 2026-12-08

### Security

- A `cfc` of your own that is older than 0.9.0 is no longer run in a project that is not trusted.
  It cannot be told to keep to its project, and was run there without that: a symbolic link in
  the project that leads to a file of yours outside of it (`notes.txt -> ~/.aws/credentials`)
  was embedded like any other file, and so reached the clipboard or the saved document. Copy,
  Save, Preview and Count Tokens now do nothing there with such a `cfc`, and a notification says
  which version is in use and which it takes, with actions to open the settings and to trust the
  project. Clear the path to `cfc` in the settings to use the bundled one, which keeps to the
  project. Trusted projects, and the bundled `cfc`, are not affected.

## [0.2.1] - 2026-12-08

### Security

- The name of a file is shown as text in the tool window. A name that begins with `<html>` was
  rendered as HTML in the table of files, and in the tooltips of the table and of the summary,
  so a repository could make a preview load a picture from the network or show something else
  than its files. The same holds now for what `cfc` warns of, for the reason a file was skipped
  for, and for the source "handed over" of the tool window.
- Characters that do not show, or make a text read as another one (a line end, a change of the
  writing direction, a character of no width, a tag character, a filler), are written out
  wherever the plugin shows a name or a message that is not its own: `invoice\u202Efdp.exe`. A
  joiner between two characters that show stays, so a family emoji and a Persian or Hindi name
  read as they are.
- In a project that is not trusted, every run (Copy, Save, Preview, Count Tokens) is made with
  `--keep-to-project`: a symbolic link that leads out of the project is reported as skipped and
  not read, where it was embedded like any other file before. The ignore files of the repository
  apply as ever. That takes `cfc` 0.9.0, which is bundled; with an older `cfc` of your own such
  links are still read, as the README says.

### Changed

- Bundles `cfc` 0.9.0.

### Fixed

- A long name that is shortened is no longer cut in the middle of a character that takes two
  places (an emoji).

## [0.2.0] - 2026-12-07

### Added

- **Copy Changed Files as LLM Context**, in the context menu of the Project view and of the editor:
  the files that differ from the last commit and the new ones, as git tells them, for the whole
  project (or repository) of the file it is called at. A setting adds the unified diff.
- **Copy Changes Since… as LLM Context** asks for a branch, a tag or a commit and copies what the work has
  changed since it left it, committed or not. It suggests the default branch of the repository.
- The two actions need git 2.30 or newer on the `PATH`. They have `cfc` start git, which runs the
  filters the repository configures; so they are disabled in a project that is not trusted.
- A **token budget** in the settings (as in `100k`; empty for none): Copy, Save, Preview and
  Count Tokens then make the document of the files that fit, the important ones first. The
  notification says how many files were left out, and the preview of the tool window lists them.
- A budget that is too small for the document even without a file, a branch that does not exist
  and a folder that is in no git repository are told as what they are.

### Changed

- Bundles `cfc` 0.8.0. With a `cfc` of your own that is older, the actions on the changed files
  say that they need a newer one, and the token budget is not applied and its field says why.

## [0.1.0] - 2026-12-06

### Added

- **Copy as LLM Context** (Ctrl+Alt+Shift+Z, on macOS ⌥⇧⌘Z) and **Save LLM Context As…** for any
  selection of files and folders in the Project view, or for the file in the editor: one document
  for a language model, as plain text, Markdown or XML.
- The **LLM Context** tool window: filters by extension, pattern, name and content, a preview of
  the files a run would embed with the estimated size, a token count, Copy and Save. The filters
  are remembered per project.
- The ignore files of the repository are respected, also when the project is a folder below its
  root; the data of the repository (`.git`) is never embedded.
- A notification after every run: files, size, tokens (`cl100k_base`), and what was skipped and why.
  A document that is too large for the clipboard is not copied; it can be saved or narrowed down.
- Settings under **Tools | cfc**: a custom `cfc` executable, the default format, the largest
  document that is copied to the clipboard, the directory tree, `.gitignore`, and patterns that
  are always ignored.
- Bundles `cfc` 0.7.0 for macOS (arm64, x64), Windows (x64) and Linux (x64, static), verified
  against the checksums of its release.

[Unreleased]: https://github.com/src-dbgr/cfc-intellij/compare/v0.2.3...HEAD
[0.2.3]: https://github.com/src-dbgr/cfc-intellij/compare/v0.2.2...v0.2.3
[0.2.2]: https://github.com/src-dbgr/cfc-intellij/compare/v0.2.1...v0.2.2
[0.2.1]: https://github.com/src-dbgr/cfc-intellij/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/src-dbgr/cfc-intellij/compare/59f20436cef1a6012011d2b13194a4ac2da8a0d4...v0.2.0
[0.1.0]: https://github.com/src-dbgr/cfc-intellij/commits/59f20436cef1a6012011d2b13194a4ac2da8a0d4
