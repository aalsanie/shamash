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
| Publish the build plugins for local testing | `./gradlew publishBuildToolsToTestRepository` |
| Exercise Gradle, Maven and a team rule against those publications | `python scripts/verify-build-plugins.py` (requires Maven and JDK 17+) |

In a pull request, describe the user-visible change and the checks you ran. If CI fails, open the **Required checks** job summary for the affected job and its next step.

## Test 1.0.0 before publication

Build the stand-alone CLI with `./gradlew :shamash-cli:installDist` and run `shamash-cli/build/install/shamash/bin/shamash version` (use `shamash.bat` on Windows). For Maven and Gradle, `publishBuildToolsToTestRepository` stages the 1.0.0 artifacts in `build/test-maven-repository`. Add its absolute `file:///` URL ahead of Central in Gradle’s plugin and dependency repositories, or in Maven’s `<pluginRepositories>` for the Shamash plugin. The consumer verification script does this automatically. [Distribution and recovery](docs/release-distribution.md).

## Licensing contributions

Contributions to core modules and the CLI are submitted under AGPL-3.0-only. IntelliJ plugin contributions remain Apache-2.0. Contributors retain their copyright and must have permission to contribute and preserve applicable third-party notices.
