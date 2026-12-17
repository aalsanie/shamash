# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: Apache-2.0

import importlib.util
from pathlib import Path
import tempfile
import subprocess
import sys
import unittest
import xml.etree.ElementTree as ET

SCRIPTS = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("coverage_summary", SCRIPTS / "coverage-summary.py")
coverage_summary = importlib.util.module_from_spec(spec)
spec.loader.exec_module(coverage_summary)


class CoverageSummaryTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.report = Path(work.name) / "report.xml"

    def write_report(self, *, missing=None, duplicate=False, extra=None, mismatch=False):
        root = ET.Element("report", name="Shamash")
        count = 0
        for module, package in coverage_summary.MODULE_PACKAGES.items():
            if module == missing:
                continue
            entry = ET.SubElement(root, "package", name=package)
            ET.SubElement(entry, "counter", type="LINE", covered="8", missed="2")
            ET.SubElement(entry, "counter", type="BRANCH", covered="3", missed="1")
            count += 1
            if duplicate and count == 1:
                second = ET.SubElement(root, "package", name=package)
                ET.SubElement(second, "counter", type="LINE", covered="8", missed="2")
                ET.SubElement(second, "counter", type="BRANCH", covered="3", missed="1")
        if extra is not None:
            entry = ET.SubElement(root, "package", name=extra)
            ET.SubElement(entry, "counter", type="LINE", covered="8", missed="2")
            ET.SubElement(entry, "counter", type="BRANCH", covered="3", missed="1")
        ET.SubElement(root, "counter", type="LINE", covered=str(count * 8 + int(mismatch)), missed=str(count * 2))
        ET.SubElement(root, "counter", type="BRANCH", covered=str(count * 3), missed=str(count))
        ET.ElementTree(root).write(self.report, encoding="unicode")

    def test_cli_help_renders_literal_percent(self):
        result = subprocess.run(
            [sys.executable, str(SCRIPTS / "coverage-summary.py"), "--help"],
            capture_output=True, text=True, check=True,
        )
        self.assertIn("90% line and branch coverage", result.stdout)

    def test_cli_writes_summary_and_enforces_threshold(self):
        self.write_report()
        output = self.report.with_name("summary.json")
        command = [
            sys.executable, str(SCRIPTS / "coverage-summary.py"),
            str(self.report), "--output", str(output),
        ]
        result = subprocess.run(command, capture_output=True, text=True, check=True)
        self.assertTrue(output.is_file())
        self.assertIn("TOTAL", result.stdout)
        result = subprocess.run([*command, "--enforce"], capture_output=True, text=True)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("TOTAL: line coverage must exceed 90%", result.stderr)

    def test_reports_all_modules_and_merged_totals(self):
        self.write_report()
        result = coverage_summary.coverage_report(self.report)
        self.assertEqual(set(coverage_summary.MODULE_PACKAGES), set(result["modules"]))
        module_count = len(coverage_summary.MODULE_PACKAGES)
        self.assertEqual(8 * module_count, result["total"]["line"]["covered"])
        self.assertEqual(10 * module_count, result["total"]["line"]["total"])
        self.assertEqual(80.0, result["total"]["line"]["percent"])
        self.assertEqual(75.0, result["total"]["branch"]["percent"])

    def test_enforcement_rejects_exactly_ninety_percent_even_when_rounded_values_match(self):
        self.write_report()
        report = coverage_summary.coverage_report(self.report)
        for item in [*report["modules"].values(), report["total"]]:
            item["line"] = {"covered": 9000, "missed": 1000, "total": 10000, "percent": 90.0}
            item["branch"] = {"covered": 90001, "missed": 9999, "total": 100000, "percent": 90.0}
        with self.assertRaisesRegex(ValueError, r"TOTAL: line coverage must exceed 90%"):
            coverage_summary.enforce_coverage(report)

    def test_enforcement_checks_each_metric_and_module(self):
        self.write_report()
        report = coverage_summary.coverage_report(self.report)
        for item in [*report["modules"].values(), report["total"]]:
            for metric in ("line", "branch"):
                item[metric] = {"covered": 91, "missed": 9, "total": 100, "percent": 91.0}
        coverage_summary.enforce_coverage(report)
        report["modules"]["shamash-psi-core"]["branch"] = {
            "covered": 90, "missed": 10, "total": 100, "percent": 90.0,
        }
        with self.assertRaisesRegex(ValueError, "shamash-psi-core: branch coverage"):
            coverage_summary.enforce_coverage(report)
        report["modules"]["shamash-psi-core"]["branch"] = {
            "covered": 91, "missed": 9, "total": 100, "percent": 91.0,
        }
        report["total"]["line"] = {"covered": 89, "missed": 11, "total": 100, "percent": 89.0}
        with self.assertRaisesRegex(ValueError, "TOTAL: line coverage"):
            coverage_summary.enforce_coverage(report)

    def test_enforcement_accepts_unrounded_values_strictly_above_threshold(self):
        self.write_report()
        report = coverage_summary.coverage_report(self.report)
        for item in [*report["modules"].values(), report["total"]]:
            for metric in ("line", "branch"):
                item[metric] = {"covered": 90001, "missed": 9999, "total": 100000, "percent": 90.0}
        coverage_summary.enforce_coverage(report)

    def test_missing_module_is_not_silently_ignored(self):
        self.write_report(missing="shamash-psi-core")
        with self.assertRaisesRegex(ValueError, "Missing LINE coverage units"):
            coverage_summary.coverage_report(self.report)

    def test_unknown_package_is_rejected(self):
        self.write_report(extra="unexpected/production")
        with self.assertRaisesRegex(ValueError, "Unmapped"):
            coverage_summary.coverage_report(self.report)

    def test_duplicate_package_is_rejected(self):
        self.write_report(duplicate=True)
        with self.assertRaisesRegex(ValueError, "duplicate package"):
            coverage_summary.coverage_report(self.report)

    def test_inconsistent_root_and_package_totals_are_rejected(self):
        self.write_report(mismatch=True)
        with self.assertRaisesRegex(ValueError, "do not match"):
            coverage_summary.coverage_report(self.report)

    def test_missing_or_empty_report_fails(self):
        with self.assertRaisesRegex(ValueError, "Missing Kover XML"):
            coverage_summary.coverage_report(self.report)
        self.report.write_text('<report name="empty"><counter type="LINE" covered="0" missed="0"/>'
                               '<counter type="BRANCH" covered="0" missed="0"/></report>')
        with self.assertRaisesRegex(ValueError, "no production packages"):
            coverage_summary.coverage_report(self.report)

    def test_duplicate_or_negative_counters_are_rejected(self):
        entry = ET.Element("package")
        ET.SubElement(entry, "counter", type="LINE", covered="-1", missed="1")
        ET.SubElement(entry, "counter", type="BRANCH", covered="1", missed="1")
        with self.assertRaisesRegex(ValueError, "Negative LINE"):
            coverage_summary.counters(entry)
        entry.find("counter[@type='LINE']").set("covered", "1")
        ET.SubElement(entry, "counter", type="BRANCH", covered="1", missed="1")
        with self.assertRaisesRegex(ValueError, "Duplicate BRANCH"):
            coverage_summary.counters(entry)


if __name__ == "__main__":
    unittest.main()
