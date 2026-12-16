# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: Apache-2.0
import contextlib
import importlib.util
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))
spec = importlib.util.spec_from_file_location("discovery_commands", SCRIPTS / "verify-plugin-tests.py")
discovery = importlib.util.module_from_spec(spec)
spec.loader.exec_module(discovery)


class DiscoveryCommandsTest(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name)

    def fixture(self, module, *, integration=False, report=True):
        source_set = "integrationTest" if integration else "test"
        source = self.root / module / "src" / source_set / "kotlin"
        source.mkdir(parents=True)
        declaration = '@Tag("essential")\n    @Test\n    fun journey()' if integration else "fun testRuns()"
        (source / "ExampleTest.kt").write_text(
            f"package sample\nclass ExampleTest {{\n    {declaration} {{}}\n}}\n", encoding="utf-8"
        )
        if report:
            results = self.root / module / "build/test-results" / source_set
            results.mkdir(parents=True)
            method = "journey()" if integration else "testRuns"
            (results / "TEST-sample.ExampleTest.xml").write_text(
                '<testsuite name="sample.ExampleTest" tests="1" failures="0" errors="0" skipped="0">'
                f'<testcase name="{method}"/></testsuite>', encoding="utf-8"
            )

    def invoke(self, *args):
        out, err = io.StringIO(), io.StringIO()
        with patch.object(discovery, "ROOT", self.root), contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            result = discovery.main(list(args))
        return result, out.getvalue(), err.getvalue()

    def test_default_requires_both_modules(self):
        self.fixture("shamash-intellij-plugin")
        self.fixture("shamash-psi-core", report=False)
        result, _, error = self.invoke()
        self.assertEqual(1, result)
        self.assertIn(":shamash-psi-core:test", error)
        self.assertIn("Expected test reports:", error)
        results = self.root / "shamash-psi-core/build/test-results/test"
        results.mkdir(parents=True)
        plugin = self.root / "shamash-intellij-plugin/build/test-results/test/TEST-sample.ExampleTest.xml"
        (results / plugin.name).write_bytes(plugin.read_bytes())
        result, output, _ = self.invoke()
        self.assertEqual(0, result)
        self.assertIn("Checking shamash-intellij-plugin", output)
        self.assertIn("Checking shamash-psi-core", output)

    def test_selected_module_does_not_require_the_other_suite(self):
        self.fixture("shamash-psi-core")
        self.assertEqual(0, self.invoke("--module", "psi")[0])

    def test_essential_journey_uses_plugin_integration_results(self):
        self.fixture("shamash-intellij-plugin", integration=True)
        self.assertEqual(0, self.invoke("--integration", "--essential")[0])

    def test_failed_journey_guidance_preserves_suite_selection(self):
        self.fixture("shamash-intellij-plugin", integration=True, report=False)
        result, _, error = self.invoke("--integration", "--essential")
        self.assertEqual(1, result)
        self.assertIn(":shamash-intellij-plugin:integrationTest -PshamashIdeJourneySuite=essential", error)

    def test_invalid_module_and_suite_combination_is_rejected(self):
        with self.assertRaises(SystemExit) as failure:
            self.invoke("--module", "psi", "--integration")
        self.assertEqual(2, failure.exception.code)


if __name__ == "__main__":
    unittest.main()
