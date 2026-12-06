# Licenses of what the plugin bundles

The plugin itself is under the MIT License ([`../LICENSE`](../LICENSE)). Its distribution contains
the `cfc` executable of [context-file-concat](https://github.com/src-dbgr/context-file-concat) for
four platforms. Two licenses come with it:

| File                          | For                                                                       |
| ----------------------------- | ------------------------------------------------------------------------- |
| `cfc-LICENSE`                 | `cfc` itself (MIT)                                                        |
| `cl100k_base.vocab.LICENSE`   | the vocabulary of the `cl100k_base` encoding that is compiled into `cfc`  |

The copies here are for reading in the repository; they are those of the `cfc` 0.6.0 release
archive for `aarch64-apple-darwin`. The build does not use them: it takes both files out of each
release archive and puts them beside the executable they belong to
(`<plugin>/bin/<target>/LICENSE` and `<plugin>/bin/<target>/cl100k_base.vocab.LICENSE`), so the
distribution always carries the licenses of exactly the binaries it ships.
