# Contributing to Shamash

For a bug report, include the Shamash version, operating system, smallest reproducing project or command, expected result and actual output. For a plugin issue, include the IntelliJ edition and build from **Help → About**. Use [GitHub Issues](https://github.com/aalsanie/shamash/issues) for ordinary bugs and the [security policy](SECURITY.md) for a private report.

## Work on a change

Use JDK 17 and the Gradle wrapper. On Windows, replace `./gradlew` with `.\gradlew.bat`.

| Task | Command |
| --- | --- |
| Run the CLI with local changes | `./gradlew :shamash-cli:run --args="scan --help"` |
| Open the plugin in a Community IDE sandbox | `./gradlew :shamash-intellij-plugin:runIde` |
| Format Kotlin | `./gradlew spotlessApply` |
| Check formatting and run JVM tests | `./gradlew spotlessCheck test` |
| Check fixture discovery after JVM tests | `python scripts/verify-plugin-tests.py` |
| Test CI, installation and verification scripts | `python -m unittest discover -s scripts/tests` |
| Build the Windows package with its bundled runtime | `.\gradlew.bat :shamash-cli:windowsDistZip` (64-bit Windows only) |
| Publish the build plugins for local testing | `./gradlew publishBuildToolsToTestRepository` |
| Exercise Gradle, Maven and a team rule against those publications | `python scripts/verify-build-plugins.py` (requires Maven and JDK 17+) |

In a pull request, describe the user-visible change and the checks you ran. If CI fails, open the **Required checks** job summary for the affected job and its next step.

## Test a local build

Build the CLI with `./gradlew :shamash-cli:installDist` and run `shamash-cli/build/install/shamash/bin/shamash version`. On Windows, use `shamash.bat`. To try the build plugins, run `./gradlew publishBuildToolsToTestRepository` and `python scripts/verify-build-plugins.py`. This exercises both plugins in separate consumer projects. Maintainers can find the release jobs in the [release workflow](.github/workflows/release.yml).

## Licensing contributions

Contributions to core modules and the CLI are submitted under AGPL-3.0-only. IntelliJ plugin contributions remain Apache-2.0. Contributors retain their copyright and must have permission to contribute and preserve applicable third-party notices.
