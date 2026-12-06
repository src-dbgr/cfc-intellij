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
machine. Publishing is stricter: `publishPlugin` refuses, in the build itself, unless all four are
set (an empty one counts as missing), and the only file it uploads is the signed one, which has to
hold the same files as the zip of this build (a signed zip left over from an earlier build is
refused). So nothing is published unsigned or stale, from a workflow or from a shell.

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
# The certificate is valid for ten years (-days 3650).
openssl req -key private_encrypted.pem -new -x509 -days 3650 -out chain.crt

# When it runs out (the date is in the last line):
openssl x509 -in chain.crt -noout -subject -enddate
```

These are the commands of the
[JetBrains documentation](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html), with
one difference: that page also converts the key (`openssl rsa -in private_encrypted.pem -out
private.pem`), which with a current OpenSSL writes the key **without** its encryption. That file
is not needed (the build signs with the encrypted key and its password), so it is not made here.
If you made it, delete it.

The JetBrains documentation uses `-days 365`; `-days 3650` is used here so that the certificate
does not run out after a year, in the middle of the plugin's life. When it has run out, make a new
one with the `openssl req` command above, for the same key, and replace the secret
`CERTIFICATE_CHAIN`. (What the Marketplace does with a certificate that has run out is not said in
that documentation.)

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

The repository secrets are enough for a release. Section 6 says how to move them to a place that
only a release tag reaches.

## 5. A release, from then on

1. Set `pluginVersion` in `gradle.properties`. There are three spellings, and the build refuses
   every other (`./gradlew releaseChannel` prints the channel of the version, or says why not):

   | Version        | Marketplace channel | GitHub release |
   | -------------- | ------------------- | -------------- |
   | `0.2.0`        | Stable (`default`)  | release        |
   | `0.2.0-beta.1` | `beta`              | pre-release    |
   | `0.2.0-rc.1`   | `beta`              | pre-release    |

   There is one channel for pre-releases, `beta`, and release candidates go to it as well: who
   wants pre-releases adds one address to the IDE
   (`https://plugins.jetbrains.com/plugins/beta/list`, under Settings, Plugins, the gear, Manage
   Plugin Repositories) and gets betas and release candidates in their order. A channel comes
   about on the Marketplace by the first upload to its name, which is why `-rc1`, `-alpha.1`,
   `-SNAPSHOT` and any other spelling are refused and do not make a channel of their own.
2. Write what changed under "Unreleased" in `CHANGELOG.md`, then `./gradlew patchChangelog`, which
   makes it the section of the version. It becomes the change notes of the listing and of the
   GitHub release.
3. Commit, and wait for the build of `main` to be green.
4. Tag and push:

   ```sh
   git tag v0.2.0
   git push origin v0.2.0
   ```

The workflow `.github/workflows/release.yml` then runs three jobs:

1. **Build, test and verify**, without any secret: it checks that the tagged commit is on `main`,
   that the tag is the version and that the version is spelled as above, takes the change notes,
   builds, tests, runs the Plugin Verifier, and passes the zip on.
2. **Sign and publish**, from a clean checkout and with the four secrets: it signs that very zip,
   checks the signature, and publishes it on the Marketplace. It runs Gradle, and so compiles the
   build logic (`buildSrc`, `build.gradle.kts`), but it compiles no code of the plugin and runs no
   test: what is published is the file that was tested and verified.
3. **GitHub release**: the signed zip and the change notes, marked as a pre-release for a beta or
   a release candidate.

An update of a listed plugin is checked by JetBrains as well, which is usually quick.

If the workflow stops before the step "Publish on JetBrains Marketplace", nothing was published:
fix it, delete the tag (`git push origin :v0.2.0`, `git tag -d v0.2.0`) and tag again. If it stops
after, the version is on the Marketplace and cannot be uploaded a second time: release the fix as
the next version.

## 6. Optional: only a release tag reaches the secrets

As set up so far, the four secrets are repository secrets: every workflow of the repository can
use them, and a tag `v*` on any commit starts the release workflow as that commit has it. For a
repository with one maintainer that is a small risk. It can be closed with two settings, which
are yours to make; nothing in the repository has to change, because the job "Sign and publish"
already runs in an environment named `release`. (GitHub creates that environment by itself, empty
and without rules, at the first release if it is not there. Until it holds secrets of its own, the
job uses the repository secrets.)

**The environment.** On GitHub: the repository, **Settings**, **Environments**.

1. Open `release`, or **New environment** with the name `release` and **Configure environment**.
2. **Deployment branches and tags**: choose **Selected branches and tags**, then **Add deployment
   branch or tag rule**, ref type **Tag**, name pattern `v*`. Now only a workflow run for a tag
   `v*` gets the secrets of this environment.
3. Optionally **Required reviewers**, with yourself: the job then waits until you approve it on
   the page of the workflow run, after the build job has passed and before anything is signed.
4. Put the four secrets into the environment (**Add environment secret**, or with the GitHub CLI):

   ```sh
   cd /path/to/cfc-intellij
   gh secret set CERTIFICATE_CHAIN --env release < ~/cfc-intellij-signing/chain.crt
   gh secret set PRIVATE_KEY --env release < ~/cfc-intellij-signing/private_encrypted.pem
   gh secret set PRIVATE_KEY_PASSWORD --env release      # asks for the value
   gh secret set PUBLISH_TOKEN --env release             # the same
   gh secret list --env release
   ```

5. Delete the repository secrets, so that the environment is the only place that has them:

   ```sh
   for name in CERTIFICATE_CHAIN PRIVATE_KEY PRIVATE_KEY_PASSWORD PUBLISH_TOKEN; do gh secret delete "$name"; done
   gh secret list                                        # empty
   ```

**The tags.** On GitHub: the repository, **Settings**, **Rules**, **Rulesets**, **New ruleset**,
**New tag ruleset**.

1. Name it (`release tags`) and set **Enforcement status** to **Active**.
2. **Bypass list**: add the role **Repository admin**. That is you; without it nobody could make a
   release tag any more.
3. **Target tags**: **Add target**, **Include by pattern**, `v*`.
4. Rules: **Restrict creations**, **Restrict updates** and **Restrict deletions**.

Now only an administrator can create, move or delete a tag `v*`. A ruleset cannot say that such a
tag has to be on `main`; that is what the first step of the workflow checks, and with the ruleset
in place only an administrator could push a tag whose workflow checks otherwise.

(The names of these settings are GitHub's at the time of writing.)

To bundle another `cfc`, see the README ("How `cfc` is bundled and verified"): it is a change of
`gradle/cfc-binaries.properties` and a release like any other.
