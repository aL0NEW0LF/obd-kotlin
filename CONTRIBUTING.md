# Contributing

Thanks for helping. Bug reports, adapter and car test results, and pull requests are all welcome.

Everyone taking part is expected to follow the [code of conduct](CODE_OF_CONDUCT.md).

## Reporting a problem

Open an issue (there are templates for bugs, adapter and car test reports, and feature requests)
and include:

- what you did, what you expected, and what happened;
- your phone and Android version;
- your adapter (brand or listing name, the version it reports, Bluetooth Classic or LE);
- your car (make, model, year, engine) and the protocol shown on the Connect screen;
- the relevant console output or log lines, if any.

**Redact your VIN** in logs, screenshots and trip files: it is personal data in the EU.

Reports from real cars and adapters are especially useful, including "it works", since the
library has so far been tested mostly against the simulator. Clone adapters are often quirky; the
exact replies to `ATZ`, `ATI` and `0100` (from the Console tab) help a lot.

**Security issues**, such as a way to send a state-changing request without enabling writes, must
not go in a public issue. Report them privately as described in [SECURITY.md](SECURITY.md).

## Before you start on a change

For anything bigger than a small fix, open an issue first so we can agree on the approach. The
[roadmap](ROADMAP.md) lists what's planned, what's a good first contribution, and what's out of
scope.

Out of scope for now: manufacturer-specific modules (ABS, airbag, transmission coding and similar)
and anything that writes to the car beyond what the library already allows behind
`ObdOptions(allowWrites = true)`.

## Setting up

1. Fork the repository and clone your fork.
2. Open the project in a recent Android Studio. The Gradle daemon runs on JDK 25, which Gradle
   downloads automatically if needed.
3. Run `./gradlew check` (`gradlew.bat check` on Windows) once to make sure everything builds.

You don't need a car or an adapter: the Connect screen has demo adapters backed by
`obd-simulator`, and the library tests use the simulator too.

## Making a change

- **Branch** from `main`, named after the change: `feat/...`, `fix/...`, `docs/...`, `chore/...`.
- **Keep `obd/` independent of `app/`.** The library must never depend on the app. `obd-core` is
  Kotlin Multiplatform: no `java.*` or Android APIs in its common code.
- **Add tests** for behaviour changes. Parser and decoder changes need unit tests; protocol
  behaviour can usually be tested against `SimulatedElm327`. If you fix a clone-adapter quirk,
  add a test with the adapter's actual reply.
- **Public API changes** in `obd/` fail `checkKotlinAbi`. If the change is intended, run
  `./gradlew updateKotlinAbi` and commit the updated `obd/*/api/*.api` file with your change.
  Avoid breaking changes unless they were agreed in an issue.
- **Document** new public library API with KDoc, and update `obd/README.md` when behaviour users
  rely on changes.
- **Style**: follow the existing code and the official Kotlin code style
  (`kotlin.code.style=official`). Comments explain why, not what.
- **Standards**: implement from SAE J1979 / ISO 15031-5 and the ELM327 datasheet, but don't copy
  text or tables from them. Fault code descriptions are written in our own words.
- **Safety**: anything that changes the car's state (clearing codes, mode 08, UDS writes, routines,
  resets, security access) must stay behind the library's write guard and must ask the user in the
  app.
- **Text in the app** goes in `app/src/main/res/values*/strings_<area>.xml`, in English, French and
  Arabic (see [Translations](#translations)).

## Translations

The app is translated into French (`values-fr`) and Arabic (`values-ar`, Modern Standard Arabic, right
to left). Corrections from native speakers, and especially from mechanics, are welcome: open a pull
request that changes the `values-fr` or `values-ar` files.

- Every text exists in all three languages with the same name; `TranslationsTest` checks this, and
  that the placeholders match.
- Placeholders are always `%1$s`, `%2$s`…, never `%d`: numbers are passed as text, so they keep the
  digits 0-9 and the `.` decimal separator of the gauges in every language.
- Counts use `<plurals>`: English needs `one` and `other`, French `one`, `many` and `other`, Arabic
  all six forms (`zero`, `one`, `two`, `few`, `many`, `other`).
- Keep technical terms as they are: OBD, PID, VIN, CAN, ELM327, Bluetooth, Wi-Fi, units.

To add a language, copy the `values-fr` folder to `values-<code>`, translate it, and add the code to
`TranslationsTest`. Android lists it in the per-app language setting by itself.

## Commit messages

Use [Conventional Commits](https://www.conventionalcommits.org/):

```
type(scope): short summary in the imperative
```

- Types: `feat`, `fix`, `docs`, `refactor`, `test`, `build`, `ci`, `chore`.
- Scopes: `app`, `obd` (several library modules), `obd-core`, `obd-android`, `obd-simulator`,
  `obd-signalsets`.
  Leave the scope out for repository-wide changes.
- Mark breaking library changes with `!` (e.g. `feat(obd-core)!: ...`) and explain them in the
  body.
- Keep each commit to one logical change.

Examples from the history:

```
feat(obd-android): add Bluetooth LE transport and scanner
refactor(obd): lowercase the library namespace to io.github.al0new0lf.obd
ci: add GitHub Actions workflow
```

Don't bump versions in your pull request; that is done when changes are merged and released.

## Pull requests

- Open the pull request against `main` and fill in the template: what changed and why, and the
  linked issue.
- Say how you tested it: unit tests, simulator, or a real car and adapter (which ones).
- CI must pass: `./gradlew check`, the app build, and the start of the release build on emulators.
- Keep pull requests focused. Unrelated clean-ups go in a separate pull request.

## Releasing the app (maintainers)

The app is released as a signed APK on GitHub Releases by `.github/workflows/app-release.yml`.
Pushing a tag starts it:

1. On `main`, set `APP_VERSION` in `gradle.properties` to the release version (`X.Y.Z`). The
   `versionCode` is derived from it (`1.2.3` → `1002003`), so it always goes up with the version.
2. Wait for CI to pass on that commit. It also starts the release build on emulators: only this build
   goes through the code optimiser (R8), so everything else can pass while it crashes at launch, as
   `0.1.0` did.
3. Tag that commit and push the tag:

   ```shell
   git tag -a app-v1.0.0 -m "Car Scanner 1.0.0"
   git push origin app-v1.0.0
   ```

The workflow checks that the tag matches `APP_VERSION`, runs `./gradlew check`, builds and signs the
release APK, verifies the signature, starts the APK on Android 12 and 17 emulators, and creates the
GitHub Release with `carscanner-X.Y.Z.apk`, its SHA-256 checksum, the signing certificate's SHA-256
digest, and notes generated from the changes since the previous release.

The emulators only show that the app opens. After a change that the optimiser can break further in, such
as a new library or new keep rules, also try the release build by hand.
`bash .github/scripts/start-app.sh <apk>` runs the same check on a phone or an emulator connected to
your computer.

### One-time setup

Create the release key once and keep it safe:

```shell
keytool -genkeypair -v -keystore carscanner-release.jks -alias carscanner \
  -keyalg RSA -keysize 4096 -validity 10000
```

Back the keystore and its passwords up somewhere outside the repository (`*.jks` is ignored by
git). **Every release must be signed with this same key**: Android refuses an update signed with a
different one, so losing the key means users have to uninstall the app, and lose its data, to move
to a new one.

Repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `APP_KEYSTORE_BASE64` | The keystore, base64-encoded: `base64 -w0 carscanner-release.jks` (PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("carscanner-release.jks"))`) |
| `APP_KEYSTORE_PASSWORD` | The keystore password |
| `APP_KEY_ALIAS` | The key alias (`carscanner` above) |
| `APP_KEY_PASSWORD` | The key password |

To build a signed release APK locally, pass the same values as Gradle properties:
`./gradlew :app:assembleRelease -PappSigningStoreFile=<path> -PappSigningStorePassword=...
-PappSigningKeyAlias=... -PappSigningKeyPassword=...` (or put them in `~/.gradle/gradle.properties`,
never in the repository). Without them, `assembleRelease` builds an unsigned APK.

## Releasing (maintainers)

The library (`obd-core`, `obd-android`, `obd-simulator`, `obd-signalsets`) is released under
`io.github.al0new0lf.obd` to a Maven repository on GitHub Pages,
<https://al0new0lf.github.io/obd-kotlin/maven>, by `.github/workflows/release.yml`. (Only `0.2.0` is
on Maven Central: Central's free tier allows too few releases a month.) Pushing a tag starts it:

1. On `main`, set `OBD_VERSION` in `gradle.properties` to the release version (no `-SNAPSHOT`) and
   update the version in `obd/README.md`.
2. Tag that commit and push the tag:

   ```shell
   git tag -a obd-v0.3.0 -m "obd 0.3.0"
   git push origin obd-v0.3.0
   ```

The workflow checks that the tag matches `OBD_VERSION` and that the version isn't released yet, runs
`./gradlew check`, signs the four modules and commits them to the `maven-repo` branch, which holds
the repository's files. It then deploys GitHub Pages: the API docs at
<https://al0new0lf.github.io/obd-kotlin/> and the whole `maven-repo` branch under `/maven`. The new
version can be downloaded a few minutes later. A released version must never be changed or deleted;
fix mistakes with a new version. Don't push to `maven-repo` by hand. To redeploy the site, run the
Docs workflow by hand from the release tag; it always includes the whole repository.

### One-time setup

Repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `SIGNING_KEY` | The ASCII-armored private GPG key: `gpg --armor --export-secret-keys <key id>` |
| `SIGNING_KEY_PASSWORD` | The key's passphrase |

Publish the public half of the signing key so users can verify the artifacts, for example
`gpg --keyserver keyserver.ubuntu.com --send-keys <key id>`.

GitHub Pages: in Settings → Pages, set the source to "GitHub Actions". Then in Settings →
Environments → `github-pages`, add a deployment tag rule `obd-v*`: by default that environment only
accepts deployments from `main`, and the site is deployed from the release tag. The first release
creates the `maven-repo` branch; if branch rules restrict who can push, allow GitHub Actions to push
to it.

To try the publishing setup locally, `./gradlew publishAllPublicationsToGithubPagesRepository` writes
the repository into `build/maven-repo`, unsigned (CI runs it too). `./gradlew publishToMavenLocal`
puts the artifacts in `~/.m2` to try them in another project.

## License

The whole repository, app and library, is licensed under the Apache License 2.0. By contributing,
you agree that your contribution is licensed under the same terms (section 5 of the
[license](LICENSE)).
