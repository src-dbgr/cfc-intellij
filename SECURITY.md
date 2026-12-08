# Security

## Supported versions

The latest release, as it is on
[JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37120-cfc-llm-context) and under the
[releases on GitHub](https://github.com/src-dbgr/cfc-intellij/releases). A fix is released as the
next version; older versions get none.

## Reporting a vulnerability

Please report it privately, through
[a security advisory of this repository](https://github.com/src-dbgr/cfc-intellij/security/advisories/new),
and not in a public issue or pull request. Useful to know are the IDE and its version, the version
of the plugin, the operating system, whether the bundled `cfc` or one of your own is in use, and
the steps that show the problem.

You get an answer in the advisory. Once a fix is released, the advisory is published and the
change is named under "Security" in [`CHANGELOG.md`](CHANGELOG.md).

## What is in scope

The plugin and how it is built and bundled: what it does in a project that is not trusted, what it
reads and writes outside of a project, how it runs `cfc`, and how the bundled `cfc` is pinned and
verified (see "How `cfc` is bundled and verified" in the [`README.md`](README.md)).

A vulnerability of `cfc` itself is reported
[to its repository](https://github.com/src-dbgr/context-file-concat/security/advisories/new),
privately as well.
