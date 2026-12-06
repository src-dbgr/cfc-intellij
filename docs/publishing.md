# Publishing on JetBrains Marketplace

What has to be done once, by a person with the accounts, and what a release is after that. Nothing
secret is ever in this repository: the build reads the key, the certificate and the token from
four environment variables, and the release workflow gets them from the secrets of the repository.

| Variable               | What it holds                                                    |
| ---------------------- | ---------------------------------------------------------------- |
| `CERTIFICATE_CHAIN`    | the certificate chain (`chain.crt`), as the file is               |
| `PRIVATE_KEY`          | the encrypted private key (`private_encrypted.pem`), as the file is |
| `PRIVATE_KEY_PASSWORD` | the password of the private key                                   |
| `PUBLISH_TOKEN`        | a token of JetBrains Marketplace (only for publishing)            |

Without `CERTIFICATE_CHAIN` the task `signPlugin` is skipped, so `./gradlew build` works on every
machine. The release workflow refuses to run without all four.

## 1. The signing key and the certificate (once)

JetBrains Marketplace signs every plugin itself; a plugin that is also signed by its author lets
the IDE check that an update comes from the same author. The key is yours: make it on your own
machine, in a directory outside of any repository.

```sh
mkdir -p ~/cfc-intellij-signing && cd ~/cfc-intellij-signing

# An RSA key of 4096 bits, encrypted with a password you are asked for (choose a long one, and keep it).
openssl genpkey -aes-256-cbc -algorithm RSA -out private_encrypted.pem -pkeyopt rsa_keygen_bits:4096

# A self-signed certificate for that key. You are asked for the password again, and for the
# fields of the certificate; "Common Name" is the name that matters (src-dbgr), the rest may stay empty.
openssl req -key private_encrypted.pem -new -x509 -days 365 -out chain.crt
```

These are the commands of the
[JetBrains documentation](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html), with
one difference: that page also converts the key (`openssl rsa -in private_encrypted.pem -out
private.pem`), which with a current OpenSSL writes the key **without** its encryption. That file
is not needed (the build signs with the encrypted key and its password), so it is not made here.
If you made it, delete it.

`-days 365` is what the JetBrains documentation uses; a longer validity (`-days 3650`) spares you
the renewal. When a certificate has run out, make a new one with the second command, for the same
key, and replace the secret `CERTIFICATE_CHAIN`. (What the Marketplace does with a certificate
that has run out is not said in that documentation.)

**Keep `private_encrypted.pem`, `chain.crt` and the password safe**: in a password manager, not
in a cloud folder in plain sight and never in a repository. With the key and its password anybody
can sign a plugin as you. If you lose them, nothing is broken for good, but you need a new key and
a new certificate, and updates are then signed by another certificate than the versions before.

Try it, before anything is uploaded (the two files are passed as they are, with their line ends):

```sh
cd /path/to/cfc-intellij
read -rs PRIVATE_KEY_PASSWORD && export PRIVATE_KEY_PASSWORD      # type the password; it is not echoed and not in the history
CERTIFICATE_CHAIN="$(cat ~/cfc-intellij-signing/chain.crt)" \
PRIVATE_KEY="$(cat ~/cfc-intellij-signing/private_encrypted.pem)" \
./gradlew clean buildPlugin signPlugin verifyPluginSignature
unset PRIVATE_KEY_PASSWORD
ls build/distributions/        # cfc-intellij-<version>.zip and cfc-intellij-<version>-signed.zip
```

## 2. The first upload, by hand

A plugin is created on the Marketplace by uploading its first version in the browser; a token can
only publish updates of a plugin that exists.

1. **Make sure the version is ready.** `pluginVersion` in `gradle.properties` is the version, and
   `CHANGELOG.md` needs a section for it: `./gradlew patchChangelog` turns "Unreleased" into
   `## [<version>] - <today>`. Commit that.
2. **Build the signed zip** as in the trial above: `build/distributions/cfc-intellij-<version>-signed.zip`.
   Upload **that** file, not the unsigned one beside it.
3. Sign in on <https://plugins.jetbrains.com> with your JetBrains Account, open your profile menu
   and choose **Upload plugin**. If you have no vendor profile yet, the site asks you to create
   one first (the vendor name: `src-dbgr`).
4. Fill in the form:

   | Field            | Value                                                                  |
   | ---------------- | ---------------------------------------------------------------------- |
   | Plugin file      | `cfc-intellij-<version>-signed.zip`                                    |
   | License          | MIT; license URL `https://github.com/src-dbgr/cfc-intellij/blob/main/LICENSE` |
   | Source code      | `https://github.com/src-dbgr/cfc-intellij`                             |
   | Tags             | at least one that fits; pick from the list the form offers (for example the ones for AI and for code tools). Do not pick a tag the plugin does not fit |
   | Channel          | Stable (the default)                                                   |

   The name (**CFC LLM Context**), the description, the change notes, the vendor and the icon are
   read from the zip: they come from `plugin.xml`, `CHANGELOG.md` and `META-INF/pluginIcon.svg`.
   No e-mail address is in the plugin; the form may ask for a contact address for the vendor
   profile, which is yours to choose.
5. Submit. **JetBrains reviews a new plugin before it is listed**; that usually takes a couple of
   working days, and they write to the address of your account if something is to be changed.
   Until then the plugin has a page (and an id in its address, `plugins.jetbrains.com/plugin/<number>-…`)
   that only you see.
6. When it is listed, put its address into the README (the "Install" section has a placeholder),
   and add screenshots on the plugin's page under "Media" (the README has placeholders for the same).

## 3. The token (once, after the first upload)

1. On <https://plugins.jetbrains.com>: profile menu, **My Tokens**, **Generate Token**. Give it a
   name (`cfc-intellij release`). The token is shown once.
2. It goes into the secrets of the repository, with the three others (next section). It is the
   key to publishing in your name: treat it like the password.

## 4. The secrets of the repository (once)

On GitHub: the repository, **Settings**, **Secrets and variables**, **Actions**, **New repository
secret**, four times, with the names of the table at the top.

Or with the GitHub CLI, which reads a value from a file or from the keyboard, so that it is never
an argument of a command and never in the history of the shell:

```sh
cd /path/to/cfc-intellij
gh secret set CERTIFICATE_CHAIN < ~/cfc-intellij-signing/chain.crt
gh secret set PRIVATE_KEY < ~/cfc-intellij-signing/private_encrypted.pem
gh secret set PRIVATE_KEY_PASSWORD      # asks for the value; paste it, then Enter
gh secret set PUBLISH_TOKEN             # the same
gh secret list                          # the four names, never the values
```

The key and the certificate are stored as the files are, with their line ends. (A value that is
Base64-encoded into one line signs as well, but `verifyPluginSignature` cannot read a certificate
in that form, and the release workflow runs it.)

## 5. A release, from then on

1. Set `pluginVersion` in `gradle.properties` (semantic versioning). A version with a pre-release
   part, `0.2.0-beta.1`, is published to the Marketplace channel of that name (`beta`), which only
   those get who added the channel to their IDE; every other version goes to the stable channel.
2. Write what changed under "Unreleased" in `CHANGELOG.md`, then `./gradlew patchChangelog`, which
   makes it the section of the version. It becomes the change notes of the listing and of the
   GitHub release.
3. Commit, and wait for the build of `main` to be green.
4. Tag and push:

   ```sh
   git tag v0.2.0
   git push origin v0.2.0
   ```

The workflow `.github/workflows/release.yml` then checks that the tag is the version, builds,
tests and verifies, signs the zip and checks the signature, publishes it on the Marketplace, and
creates a GitHub release with the signed zip and the change notes. An update of a listed plugin is
checked by JetBrains as well, which is usually quick.

If the workflow stops before "Publish", nothing was published: fix it, delete the tag
(`git push origin :v0.2.0`, `git tag -d v0.2.0`) and tag again. If it stops after, the version is
on the Marketplace and cannot be uploaded a second time: release the fix as the next version.

To bundle another `cfc`, see the README ("How `cfc` is bundled and verified"): it is a change of
`gradle/cfc-binaries.properties` and a release like any other.
