# Licenses of what the plugin bundles

The plugin itself is under the MIT License ([`../LICENSE`](../LICENSE)). Its distribution contains
the `cfc` executable of [context-file-concat](https://github.com/src-dbgr/context-file-concat) for
several platforms. Two licenses come with it:

| File                          | For                                                                       |
| ----------------------------- | ------------------------------------------------------------------------- |
| `cfc-LICENSE`                 | `cfc` itself (MIT)                                                        |
| `cl100k_base.vocab.LICENSE`   | the vocabulary of the `cl100k_base` encoding that is compiled into `cfc`  |

The copies here are for reading in the repository. They are those of the release that
[`gradle/cfc-binaries.properties`](../gradle/cfc-binaries.properties) pins, and the build holds them
to that: `./gradlew check` (task `verifyCfcLicenses`) compares each copy with the file in every
release archive, line ends aside, and fails if one differs. After raising the pinned version, a
failure of that task means the release changed a license text; copy the new text from
`build/cfc/bundle/<target>/` then.

The distribution does not use these copies: the build takes both files out of each release archive
and puts them beside the executable they belong to (`<plugin>/bin/<target>/LICENSE` and
`<plugin>/bin/<target>/cl100k_base.vocab.LICENSE`), so it always carries the licenses of exactly
the binaries it ships.
