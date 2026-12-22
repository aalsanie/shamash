# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: AGPL-3.0-only
"""Exercise the shell steps shipped to action users, including the fallback for older CLIs."""

import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest


ROOT = Path(__file__).resolve().parents[2]


def step_script(path, name):
    step = path.read_text(encoding="utf-8").split(f"- name: {name}\n", 1)[1].split("\n    - name:", 1)[0]
    return textwrap.dedent(step.split("run: |\n", 1)[1])


class ActionScanTest(unittest.TestCase):
    def check_shell(self, windows, shell):
        if not shell:
            self.skipTest("Shell not installed on this runner")
        with tempfile.TemporaryDirectory() as directory:
            temp = Path(directory)
            action = temp / ("step.ps1" if windows else "step.sh")
            launcher = temp / ("test scanner.ps1" if windows else "test scanner.sh")
            action.write_text(step_script(ROOT / "action.yml", "Run Shamash (Windows)" if windows else "Run Shamash (Unix)"), encoding="utf-8")
            launcher.write_text(
                ("$args | Set-Content -LiteralPath $env:SCAN_ARGS -Encoding UTF8\n"
                 "if ($env:RICH) { Add-Content -LiteralPath $env:GITHUB_STEP_SUMMARY -Value 'Detailed finding' }\n"
                 "exit ([int]$env:SCAN_CODE)\n") if windows else
                ("#!/usr/bin/env bash\nprintf '%s\\n' \"$@\" > \"$SCAN_ARGS\"\n"
                 "if [[ -n \"$RICH\" ]]; then echo 'Detailed finding' >> \"$GITHUB_STEP_SUMMARY\"; fi\nexit \"$SCAN_CODE\"\n"),
                encoding="utf-8", newline="\n",
            )
            launcher.chmod(0o755)
            summary, output, args_file = (temp / name for name in ("summary.md", "output.txt", "args.txt"))
            command = [shell, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File"] if windows else [shell]
            env = dict(os.environ, GITHUB_ACTIONS="true", GITHUB_STEP_SUMMARY=summary.as_posix(), GITHUB_OUTPUT=output.as_posix(),
                       SCAN_ARGS=args_file.as_posix(), SHAMASH_BIN=launcher.as_posix(), SHAMASH_PROJECT="project with spaces",
                       SHAMASH_CONFIG="policy/team rules.yml", SHAMASH_ALLOW_DISCOVERY="false", SHAMASH_ALL_FINDINGS="true", SHAMASH_FAIL_ON="WARNING", SHAMASH_VERBOSE="true")
            for code, rich, expected in ((0, "", "discovery"), (2, "", "build"), (3, "", "incomplete"),
                                         (4, "", "threshold"), (4, "1", "Detailed finding"), (19, "", "failed step")):
                with self.subTest(code=code, rich=rich, shell=shell):
                    summary.write_text("Earlier step content\n", encoding="utf-8")
                    output.write_text("", encoding="utf-8")
                    run = subprocess.run(command + [action.as_posix()], env=dict(env, SCAN_CODE=str(code), RICH=rich),
                                         capture_output=True, text=True, timeout=30)
                    self.assertEqual(code, run.returncode, run.stderr)
                    self.assertEqual(f"exit-code={code}", output.read_text(encoding="utf-8-sig").strip())
                    report = summary.read_text(encoding="utf-8-sig")
                    self.assertIn(expected.lower(), report.lower())
                    self.assertIn("Earlier step content", report)
                    self.assertEqual(0 if rich else 1, report.count("### Shamash"))
                    self.assertEqual(["scan", "--project", env["SHAMASH_PROJECT"], "--fail-on", "WARNING", "--config",
                                      env["SHAMASH_CONFIG"], "--all-findings", "--verbose"],
                                     args_file.read_text(encoding="utf-8-sig").splitlines())
            for allow, expected in (("false", True), ("true", False)):
                run = subprocess.run(command + [action.as_posix()], env=dict(env, SHAMASH_ALLOW_DISCOVERY=allow,
                                     SHAMASH_CONFIG="", SCAN_CODE="0", RICH=""), capture_output=True, text=True, timeout=30)
                self.assertEqual(0, run.returncode, run.stderr)
                self.assertEqual(expected, "--require-config" in args_file.read_text(encoding="utf-8-sig").splitlines())
            args_file.unlink()
            invalid = subprocess.run(command + [action.as_posix()], env=dict(env, SHAMASH_VERBOSE="maybe"),
                                     capture_output=True, text=True, timeout=30)
            self.assertEqual(2, invalid.returncode, invalid.stderr)
            self.assertIn("Use true or false", invalid.stdout)
            self.assertFalse(args_file.exists())

    def test_unix_scan_step(self):
        git_bash = Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Git/bin/bash.exe"
        self.check_shell(False, str(git_bash) if os.name == "nt" and git_bash.is_file() else shutil.which("bash"))

    def test_windows_scan_step(self):
        self.check_shell(True, shutil.which("powershell") or shutil.which("pwsh"))


class RequiredChecksTest(unittest.TestCase):
    def test_summary_explains_docs_only_and_each_failed_gate(self):
        source = step_script(ROOT / ".github/workflows/ci.yml", "Verify required jobs").split("python - <<'PY'\n", 1)[1].split("\nPY", 1)[0]
        jobs = ("authorize", "coverage", "build-test", "ide-journeys", "packaged-cli-smoke", "plugin-verifier", "library-verification", "qodana")
        with tempfile.TemporaryDirectory() as directory:
            summary = Path(directory) / "summary.md"
            for classification, failures, expected, phrase in (("false", [], 0, "documentation only"), ("true", [], 0, "All required"),
                                                               ("true", ["coverage", "ide-journeys"], 1, "IDE version"),
                                                               ("invalid", [], 1, "Preflight")):
                with self.subTest(classification=classification, failures=failures):
                    needs = {name: {"result": "skipped" if classification == "false" else "success"} for name in jobs}
                    needs["preflight"] = {"result": "success", "outputs": {"expensive": classification}}
                    for name in failures:
                        needs[name]["result"] = "failure"
                    summary.write_text("", encoding="utf-8")
                    run = subprocess.run([sys.executable, "-c", source], capture_output=True, text=True,
                                         env=dict(os.environ, NEEDS_JSON=json.dumps(needs), GITHUB_STEP_SUMMARY=str(summary)))
                    self.assertEqual(expected, run.returncode, run.stderr)
                    report = summary.read_text(encoding="utf-8")
                    self.assertIn(phrase, report)
                    for name in failures:
                        self.assertIn(name, report)
