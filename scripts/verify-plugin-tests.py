# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: Apache-2.0

from __future__ import annotations

import argparse
import os
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

from verification_support import ROOT


def expected_tests(
    source_root: Path, *, junit5: bool = False, essential_only: bool = False, benchmark_only: bool = False
) -> dict[str, set[str]]:
    expected = {}
    for path in source_root.rglob("*.kt"):
        source = path.read_text(encoding="utf-8")
        if junit5 and bool(re.search(r'^\s*@Tag\("benchmark"\)\s*$', source, re.MULTILINE)) != benchmark_only:
            continue
        if junit5:
            methods = set()
            annotations = re.finditer(
                r"(?P<annotations>(?:^\s*@[\w.]+(?:\([^)]*\))?\s*\n)+)\s*fun\s+(?P<method>\w+)\s*\(",
                source,
                re.MULTILINE,
            )
            for match in annotations:
                declared = match.group("annotations")
                if not re.search(r"^\s*@(?:org\.junit\.jupiter\.api\.)?Test\s*$", declared, re.MULTILINE):
                    continue
                if essential_only and not re.search(
                    r'^\s*@(?:org\.junit\.jupiter\.api\.)?Tag\("essential"\)\s*$',
                    declared,
                    re.MULTILINE,
                ):
                    continue
                methods.add(match.group("method"))
        else:
            methods = set(re.findall(r"^\s+fun (test\w+)\s*\(", source, re.MULTILINE))
        if not methods:
            continue
        package = re.search(r"^package ([\w.]+)$", source, re.MULTILINE)
        classes = re.findall(r"^class (\w+)", source, re.MULTILINE)
        if package is None or len(classes) != 1:
            raise ValueError(f"Cannot determine test class: {path}")
        expected[package[1] + "." + classes[0]] = methods
    if not expected:
        raise ValueError("No IntelliJ test methods found in source")
    return expected


def verify(
    source_root: Path,
    results_root: Path,
    *,
    junit5: bool = False,
    essential_only: bool = False,
    benchmark_only: bool = False,
) -> None:
    expected = expected_tests(
        source_root, junit5=junit5, essential_only=essential_only, benchmark_only=benchmark_only
    )
    reports = {}
    for path in results_root.glob("TEST-*.xml"):
        suite = ET.parse(path).getroot()
        name = suite.get("name")
        if name in reports:
            raise ValueError(f"Duplicate test report: {name}")
        reports[name] = suite
    for name, methods in sorted(expected.items()):
        suite = reports.get(name)
        if suite is None:
            raise ValueError(f"IntelliJ test class did not run: {name}")
        actual = {
            (case.get("name") or "").removesuffix("()") if junit5 else case.get("name")
            for case in suite.findall("testcase")
        }
        if actual != methods or int(suite.get("tests", "0")) != len(methods):
            raise ValueError(f"Test discovery mismatch for {name}: expected {sorted(methods)}, got {sorted(actual)}")
        for status in ("failures", "errors", "skipped"):
            if int(suite.get(status, "0")) != 0:
                raise ValueError(f"IntelliJ test report has {status}: {name}")
        if any(case.find(status) is not None for case in suite.findall("testcase") for status in ("failure", "error", "skipped")):
            raise ValueError(f"IntelliJ test case did not pass: {name}")
    print(f"Verified execution of {sum(map(len, expected.values()))} IntelliJ tests across {len(expected)} classes.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify all expected IntelliJ tests actually executed")
    parser.add_argument("--module", choices=("all", "plugin", "psi"), default="all",
                        help="Fixture module to check (default: both plugin and PSI core)")
    parser.add_argument("--integration", action="store_true", help="Check JUnit 5 Starter/Driver IDE journeys")
    parser.add_argument("--essential", action="store_true", help="Check only JUnit 5 tests tagged essential")
    parser.add_argument("--benchmark", action="store_true", help="Check only opt-in JUnit 5 benchmarks")
    args = parser.parse_args(argv)
    if (args.essential or args.benchmark) and not args.integration:
        parser.error("--essential and --benchmark require --integration")
    if args.essential and args.benchmark:
        parser.error("--essential and --benchmark cannot be combined")
    if args.integration and args.module == "psi":
        parser.error("Real IDE journeys belong to the plugin; omit --module or use --module plugin")
    modules = (
        ["shamash-intellij-plugin"] if args.integration or args.module == "plugin" else
        ["shamash-psi-core"] if args.module == "psi" else
        ["shamash-intellij-plugin", "shamash-psi-core"]
    )
    for name in modules:
        module = ROOT / name
        source_root = module / ("src/integrationTest/kotlin" if args.integration else "src/test/kotlin")
        results_root = module / ("build/test-results/integrationTest" if args.integration else "build/test-results/test")
        try:
            print(f"Checking {name}:")
            verify(
                source_root, results_root,
                junit5=args.integration, essential_only=args.essential, benchmark_only=args.benchmark,
            )
        except (ValueError, OSError, ET.ParseError) as failure:
            print(f"Test execution could not be verified: {failure}", file=sys.stderr)
            task = "integrationTest" if args.integration else "test"
            wrapper = "gradlew.bat" if os.name == "nt" else "./gradlew"
            suite = "benchmark" if args.benchmark else "essential" if args.essential else "full"
            selection = f" -PshamashIdeJourneySuite={suite}" if args.integration else ""
            print(f"Next: run {wrapper} :{name}:{task}{selection}, inspect any failing tests, then rerun this check.",
                  file=sys.stderr)
            print(f"Expected test reports: {results_root}", file=sys.stderr)
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
