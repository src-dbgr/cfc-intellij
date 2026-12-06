# Changelog

All notable changes to the cfc plugin for JetBrains IDEs are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), the versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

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

[Unreleased]: https://github.com/src-dbgr/cfc-intellij/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/src-dbgr/cfc-intellij/commits/v0.1.0
