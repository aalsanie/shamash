# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: AGPL-3.0-only

import importlib.util
import io
from pathlib import Path
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[1] / "ci-gradle-retry.py"
spec = importlib.util.spec_from_file_location("ci_gradle_retry", SCRIPT)
retry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(retry)


class FakeProcess:
    def __init__(self, code, log):
        self.returncode = code
        self.stdout = io.StringIO(log)

    def __enter__(self):
        return self

    def __exit__(self, *args):
        self.stdout.close()

    def wait(self):
        return self.returncode


class CiGradleRetryTest(unittest.TestCase):
    WRAPPER_504 = (
        "java.io.IOException: Server returned HTTP response code: 504 for URL: "
        "https://github.com/gradle/gradle-distributions/releases/download/v8.14.5/gradle-8.14.5-bin.zip"
    )
    KOTLIN_504 = (
        "Could not GET 'https://github.com/JetBrains/kotlin/releases/download/v2.2.21/"
        "kotlin-compiler-embeddable-2.2.21.jar'. Received status code 504 from server"
    )

    UNRESOLVED_PLUGIN = (
        "org.gradle.api.plugins.UnknownPluginException: Plugin [id: 'org.gradle.toolchains.foojay-resolver-convention', "
        "version: '1.0.0'] was not found in any of the following sources:\n"
        "\n"
        "- Gradle Core Plugins (plugin is not in 'org.gradle' namespace)\n"
        "- Included Builds (No included builds contain this plugin)\n"
        "- Plugin Repositories (could not resolve plugin artifact 'org.gradle.toolchains.foojay-resolver-convention:"
        "org.gradle.toolchains.foojay-resolver-convention.gradle.plugin:1.0.0')\n"
        "  Searched in the following repositories:\n"
        "    MavenRepo\n"
        "    Gradle Central Plugin Repository\n"
    )
    PLUGIN_WITHOUT_VERSION = (
        "Plugin [id: 'com.example.missing'] was not found in any of the following sources:\n"
        "\n"
        "- Gradle Core Plugins (plugin is not in 'org.gradle' namespace)\n"
        "- Plugin Repositories (plugin dependency must include a version number for this source)\n"
    )

    def test_gradle_wrapper_and_kotlin_release_504_are_retryable(self):
        self.assertTrue(retry.retryable_artifact_failure(self.WRAPPER_504))
        self.assertTrue(retry.retryable_artifact_failure(self.KOTLIN_504))

    def test_distributions_timeout_and_http_503_are_retryable(self):
        self.assertTrue(retry.retryable_artifact_failure(
            "Downloading from https://services.gradle.org/distributions/gradle-8.14.5-bin.zip failed: timeout (10000ms)"
        ))
        self.assertTrue(retry.retryable_artifact_failure(
            "HTTP response code: 503 for URL: https://downloads.gradle.org/distributions/gradle-8.14.5-bin.zip"
        ))

    def test_portal_status_retries_require_a_transient_http_status(self):
        url = "https://plugins.gradle.org/m2/org/gradle/toolchains/foojay/marker.pom"
        self.assertTrue(retry.retryable_artifact_failure(f"Could not GET '{url}'. Received status code 503"))
        self.assertFalse(retry.retryable_artifact_failure(f"Could not GET '{url}'. Received status code 404"))

    def test_unresolved_plugin_marker_is_retried_and_recovers(self):
        procs = [FakeProcess(1, self.UNRESOLVED_PLUGIN), FakeProcess(0, "BUILD SUCCESSFUL\n")]
        with patch.object(retry.subprocess, "Popen", side_effect=procs) as popen, patch.object(retry.time, "sleep") as sleep, patch("builtins.print") as output:
            self.assertEqual(0, retry.run(["./gradlew", "integrationTest"]))
        self.assertEqual(2, popen.call_count)
        sleep.assert_called_once_with(5)
        self.assertFalse(any("tests have not run" in str(call.args[0]) for call in output.call_args_list))

    def test_unresolved_plugin_marker_fails_with_guidance_after_every_attempt(self):
        procs = [FakeProcess(1, self.UNRESOLVED_PLUGIN) for _ in range(4)]
        with patch.object(retry.subprocess, "Popen", side_effect=procs) as popen, patch.object(retry.time, "sleep") as sleep, patch("builtins.print") as output:
            self.assertEqual(1, retry.run(["./gradlew", "integrationTest"]))
        self.assertEqual(4, popen.call_count)
        self.assertEqual([5, 15, 30], [x.args[0] for x in sleep.call_args_list])
        self.assertIn("tests have not run", output.call_args.args[0])

    def test_compiler_or_test_failures_never_retry(self):
        for log in (
            "e: Unresolved reference: Thing\nCompilation error",
            "42 tests completed, 2 failed\n" + self.KOTLIN_504,
            "42 tests completed, 2 failed\n" + self.UNRESOLVED_PLUGIN,
            self.PLUGIN_WITHOUT_VERSION,
            "Execution failed for task ':foo:spotlessKotlinCheck'",
            "HTTP response code: 500 for URL: https://github.com/gradle/gradle-distributions/releases/download/x",
            "HTTP response code: 504 for URL: https://example.com/file",
            "Downloading https://downloads.gradle.org/distributions/gradle.zip\nHTTP response code: 504 for URL: https://example.com/file",
        ):
            with self.subTest(log=log):
                self.assertFalse(retry.retryable_artifact_failure(log))

    def test_recovers_from_transient_network_failure(self):
        procs = [FakeProcess(1, self.WRAPPER_504), FakeProcess(0, "BUILD SUCCESSFUL\n")]
        with patch.object(retry.subprocess, "Popen", side_effect=procs) as popen, patch.object(retry.time, "sleep") as sleep, patch("builtins.print"):
            self.assertEqual(0, retry.run(["./gradlew", "test"]))
        self.assertEqual(2, popen.call_count)
        sleep.assert_called_once_with(5)

    def test_never_retries_real_build_failure(self):
        with patch.object(retry.subprocess, "Popen", return_value=FakeProcess(1, "1 tests completed, 1 failed")) as popen, patch.object(retry.time, "sleep") as sleep, patch("builtins.print"):
            self.assertEqual(1, retry.run(["./gradlew", "test"]))
        popen.assert_called_once()
        sleep.assert_not_called()

    def test_unrepresentable_output_keeps_the_real_build_failure(self):
        output = io.BytesIO()
        with io.TextIOWrapper(output, encoding="cp1252", write_through=True) as console:
            with (
                patch.object(retry.sys, "stdout", console),
                patch.object(
                    retry.subprocess,
                    "Popen",
                    return_value=FakeProcess(1, "\u2588 spotless formatting failed\n"),
                ) as popen,
                patch.object(retry.time, "sleep") as sleep,
            ):
                self.assertEqual(1, retry.run(["./gradlew", "spotlessCheck"]))
            self.assertIn(b"\\u2588 spotless formatting failed", output.getvalue())
        popen.assert_called_once()
        sleep.assert_not_called()

    def test_fails_if_every_download_attempt_fails(self):
        with patch.object(retry.subprocess, "Popen", side_effect=[FakeProcess(1, self.KOTLIN_504) for _ in range(4)]) as popen, patch.object(retry.time, "sleep") as sleep, patch("builtins.print"):
            self.assertEqual(1, retry.run(["./gradlew", "test"]))
        self.assertEqual(4, popen.call_count)
        self.assertEqual([5, 15, 30], [x.args[0] for x in sleep.call_args_list])


if __name__ == "__main__":
    unittest.main()
