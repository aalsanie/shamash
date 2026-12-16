# Distributing Shamash 1.0.0

One release tag, `v1.0.0`, coordinates the CLI, the Maven Central libraries, both build plugins, the GitHub Action, and IntelliJ Marketplace. Distroplane distributes the CLI from the public GitHub Release to package managers. Its input is the exact ZIP produced by that build.

| Channel | What users get | When it is available |
| --- | --- | --- |
| GitHub Releases | CLI ZIP, source archive, IntelliJ ZIP and SHA-256 manifest | The release workflow publishes the signed-off artifacts. |
| Maven Central | `shamash-asm-core`, `shamash-artifacts`, `shamash-export`, CLI runtime, Maven plugin, Gradle implementation and its marker | Central accepts the signed deployment. |
| Gradle Plugin Portal | `id("io.github.aalsanie.shamash") version "1.0.0"` | The Portal publishes the plugin submission and, for a first listing, approves it. |
| IntelliJ Marketplace | Shamash 1.0.0 for supported IDE builds | Marketplace publishes the submitted plugin. |
| Homebrew | `brew install aalsanie/tap/shamash` | The generated formula lands in `aalsanie/homebrew-tap`. |
| SDKMAN, optional | `sdk install shamash 1.0.0` | SDKMAN has approved the `shamash` candidate and confirmed the release registration. Users need a Java 17+ runtime. |

## Release setup

Maven Central receives the signed Maven plugin with both goals and its CLI dependency. After Central succeeds, the `publish-gradle-plugin` job validates the Gradle submission and runs `:shamash-gradle-plugin:publishPlugins` using the Portal account’s `GRADLE_PUBLISH_KEY` and `GRADLE_PUBLISH_SECRET` repository secrets. The account needs publishing access to the plugin ID. Confirm the listing and resolve `1.0.0` in a clean Gradle build. [Portal publishing credentials](https://plugins.gradle.org/docs/publish-plugin-auth).

The Homebrew job uses `HOMEBREW_TAP_TOKEN` with permission to push a review branch and open a pull request in `aalsanie/homebrew-tap`. Configure it as a release secret. Shamash's normal repository token downloads the GitHub Release. The Distroplane provider generates the formula from `distroplane.json`, embedding the verified ZIP digest, AGPL-3.0-only license and an OpenJDK 17 dependency. Its JVM layout installs both `bin` and `lib`.

Enable SDKMAN once the vendor owns the candidate. Set repository variable `SHAMASH_SDKMAN_ENABLED=true` and secrets `SDKMAN_VENDOR_EMAIL` and `SDKMAN_VENDOR_PASSWORD`. Its separate release job reads `distroplane.sdkman.json` and registers the same URL and digest as a universal archive. [Homebrew provider](https://github.com/aalsanie/distroplane/blob/v1.0.0/providers/homebrew/README.md) · [SDKMAN provider](https://github.com/aalsanie/distroplane/blob/v1.0.0/providers/sdkman/README.md).

## Verify before tagging

Use Distroplane CLI 1.0.0 and its matching Homebrew and SDKMAN provider executables on `PATH`. Run these commands from the Shamash checkout.

```sh
./gradlew :shamash-cli:distZip publishBuildToolsToTestRepository
python scripts/verify-build-plugins.py
python scripts/verify-distribution.py
distroplane plan --config distroplane.json --state-dir build/distribution/homebrew
distroplane plan --config distroplane.sdkman.json --state-dir build/distribution/sdkman
```

Run `python scripts/verify-distribution.py --plan <printed-plan-path>` for each plan. It checks that the artifact bytes, version and public URL match. macOS CI installs the generated Homebrew formula with the candidate ZIP, then runs `version`, `init` and `validate`. On release, the workflow downloads the public ZIP, checks the published SHA-256 manifest, and submits each enabled destination from its own workspace.

## Complete a pending release

After both build-plugin versions are publicly available, run `python scripts/verify-build-plugins.py --published` from the tagged checkout. This resolves the Gradle marker from the Plugin Portal and Maven artifacts from Central in fresh caches. It verifies that real consumer builds reject and then clear violations, including one from the example team registry.

A Homebrew PR opens against `aalsanie/homebrew-tap`. Review its URL, version and digest, then merge. Run `brew update`, `brew install aalsanie/tap/shamash` and `shamash version` in a clean install. An SDKMAN submission can likewise await registry confirmation. Keep the destination-specific recovery bundle uploaded by the job. For an uncertain or pending result, restore that bundle and use Distroplane's `resume` with the original plan and run IDs and `reconcile-only`. The Action documents how to restore the same workspace and supply the credential mapping. [Distroplane recovery](https://github.com/aalsanie/distroplane/blob/58132454dc7b276d7f3d25989686f0db41869836/docs/github-actions.md#pending-releases).

The Windows ZIP already ships a working batch launcher and runtime libraries. Distroplane's WinGet provider requires an EXE or MSI, including for a nested ZIP installer. A native Windows installer would be the next deliverable for that channel. The npm provider takes an npm package tarball. The existing JVM ZIP fits Homebrew and SDKMAN directly. [WinGet installer formats](https://github.com/aalsanie/distroplane/blob/v1.0.0/providers/winget/README.md) · [npm package requirements](https://github.com/aalsanie/distroplane/blob/v1.0.0/providers/npm/README.md).
