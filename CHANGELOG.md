# Changelog

All notable changes to the cfc plugin for JetBrains IDEs are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), the versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- **Copy as LLM Context** and **Save LLM Context As…** in the context menu of the Project view,
  for any selection of files and folders.
- The **LLM Context** tool window: filters, a preview of the files a run would embed, a token
  count, Copy and Save. The filters are remembered per project.
- Settings under **Tools | cfc**: a custom `cfc` executable, the default format, the largest
  document that is copied to the clipboard, the directory tree, `.gitignore` and patterns that
  are always ignored.
- `cfc` 0.6.0 is bundled for macOS (arm64, x64), Windows (x64) and Linux (x64).
