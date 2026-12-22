# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: AGPL-3.0-only
"""The IDE versions the plugin declares, verifies, tests in CI and documents must agree."""

from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]


def branch(version):
    year, release = version.split(".")[:2]
    return year[2:] + release


class SupportedIdesTest(unittest.TestCase):
    def test_declared_range_verifier_list_journeys_and_docs_agree(self):
        build = (ROOT / "shamash-intellij-plugin/build.gradle.kts").read_text(encoding="utf-8")
        supported = re.findall(r'"([\d.]+)"', re.search(r"val supportedIdes = listOf\((.*)\)", build).group(1))
        oldest, newest = supported[0], supported[-1]
        self.assertEqual(sorted(supported, key=lambda version: [int(part) for part in version.split(".")]), supported)
        self.assertEqual(branch(oldest), re.search(r'sinceBuild = "(\d+)\.', build).group(1))
        self.assertEqual(branch(newest), re.search(r'untilBuild = "(\d+)\.\*"', build).group(1))

        workflow = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        journeys = re.findall(r'- ide: "([\d.]+)"\n\s+suite: (\w+)', workflow)
        self.assertEqual(set(supported), {ide for ide, _ in journeys})
        for suite in ("full", "benchmark"):
            self.assertLessEqual({oldest, newest}, {ide for ide, name in journeys if name == suite})

        guide = (ROOT / "docs/intellij-migration.md").read_text(encoding="utf-8")
        self.assertIn(f"IntelliJ IDEA {oldest} through {newest}", guide)


if __name__ == "__main__":
    unittest.main()
