from __future__ import annotations

import glob
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path


def fail(message: str, output: str = "") -> None:
    if output:
        print(output, file=sys.stderr)
    raise SystemExit(message)


def locate(package: Path) -> tuple[Path, Path]:
    """Return the directory holding the license files and the launcher of an extracted distribution."""
    native = package / "shamash.exe"
    if native.is_file():
        return package, native
    roots = sorted(path for path in package.iterdir() if path.is_dir() and path.name.startswith("shamash-"))
    if len(roots) != 1:
        fail(f"Expected one extracted Shamash distribution, found {len(roots)}")
    return roots[0], roots[0] / "bin" / ("shamash.bat" if os.name == "nt" else "shamash")


def without_java(environment: dict[str, str]) -> dict[str, str]:
    """The Windows package must start from its bundled runtime, so hide every installed JDK from it."""
    kept = {name: value for name, value in environment.items() if name.upper() not in ("JAVA_HOME", "PATH")}
    kept["PATH"] = str(Path(environment.get("SystemRoot", r"C:\Windows")) / "System32")
    return kept


def run_cli(
    executable: Path,
    *args: str,
    cwd: Path | None = None,
    env: dict[str, str] | None = None,
) -> subprocess.CompletedProcess[str]:
    if os.name == "nt":
        command_line = subprocess.list2cmdline([str(executable), *args])
        command = ["cmd.exe", "/d", "/s", "/c", command_line]
    else:
        command = [str(executable), *args]

    return subprocess.run(
        command,
        cwd=cwd,
        env=env,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        check=False,
    )


def main() -> None:
    if len(sys.argv) != 2:
        fail("usage: cli-smoke-test.py <shamash-cli.zip-glob>")

    matches = sorted(Path(path).resolve() for path in glob.glob(sys.argv[1]))
    if not matches:
        fail(f"CLI distribution not found: {sys.argv[1]}. Build :shamash-cli:distZip, then pass its ZIP path.")
    if len(matches) != 1:
        names = "\n".join(f"  {path}" for path in matches)
        fail(f"Multiple CLI archives matched. Pass the exact candidate ZIP to cli-smoke-test.py:\n{names}")

    zip_path = matches[0]
    if not zipfile.is_zipfile(zip_path):
        fail(f"Invalid CLI distribution ZIP: {zip_path}")

    with tempfile.TemporaryDirectory(prefix="shamash-smoke-") as temp_dir:
        temp = Path(temp_dir)
        package = temp / "package"
        with zipfile.ZipFile(zip_path) as archive:
            archive.extractall(package)

        root, executable = locate(package)
        if not executable.is_file():
            fail(f"CLI launcher not found: {executable}")

        bundled_runtime = executable.suffix == ".exe"
        env = without_java(dict(os.environ)) if bundled_runtime else None
        if bundled_runtime and not (root / "runtime" / "legal" / "java.base" / "LICENSE").is_file():
            fail("Missing the license of the bundled Java runtime.")
        if os.name != "nt":
            executable.chmod(executable.stat().st_mode | stat.S_IXUSR)

        version = run_cli(executable, "version", env=env)
        if version.returncode != 0 or "shamash-cli" not in version.stdout:
            fail("Packaged CLI version command failed.", version.stdout)

        licensed = run_cli(executable, "license", env=env)
        if licensed.returncode != 0 or "AGPL-3.0-only" not in licensed.stdout:
            fail("Packaged CLI license command failed.", licensed.stdout)
        if not (root / "LICENSE").read_text(encoding="utf-8").lstrip().startswith("GNU AFFERO GENERAL PUBLIC LICENSE"):
            fail("Missing packaged AGPL license.")
        if not (root / "THIRD_PARTY_NOTICES.md").is_file():
            fail("Missing packaged third-party notices.")

        for name in ("ASM-BSD-3-Clause.txt", "SLF4J-MIT.txt"):
            if not (root / "LICENSES" / name).is_file():
                fail(f"Missing bundled license: {name}")

        javac = shutil.which("javac")
        if javac is None:
            fail("javac not found")

        fixture = temp / "fixture"
        classes = fixture / "build" / "classes" / "java" / "main"
        classes.mkdir(parents=True)
        source = fixture / "App.java"
        source.write_text(
            "package com.example; public class App { public static void main(String[] args) {} }\n",
            encoding="utf-8",
        )

        compile_result = subprocess.run(
            [javac, "-d", str(classes), str(source)],
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            check=False,
        )
        if compile_result.returncode != 0:
            fail("Smoke fixture compilation failed.", compile_result.stdout)

        scan = run_cli(executable, "scan", cwd=fixture, env=env)
        if scan.returncode != 0:
            fail("Packaged CLI discovery scan failed.", scan.stdout)

        combined_output = version.stdout + "\n" + scan.stdout
        if "SLF4J(W)" in combined_output:
            fail("Packaged CLI emitted SLF4J provider warnings.", combined_output)
        if "Shamash - discovery scan" not in scan.stdout:
            fail("Packaged CLI output did not identify a discovery scan.", scan.stdout)
        if "1 class scanned" not in scan.stdout.lower():
            fail("Packaged CLI output did not report scanned classes.", scan.stdout)
        if (fixture / "shamash").exists() or (fixture / ".shamash").exists():
            fail("Configless discovery scan mutated the fixture project.")

        strict = run_cli(executable, "scan", "--require-config", cwd=fixture, env=env)
        if strict.returncode != 2:
            fail("The CI check accepted a project without a policy.", strict.stdout)
        init = run_cli(executable, "init", cwd=fixture, env=env)
        if init.returncode != 0:
            fail("CLI initialization failed.", init.stdout)
        policy = fixture / "shamash/configs/asm.yml"
        policy.rename(policy.with_suffix(".yaml"))
        strict = run_cli(executable, "scan", "--require-config", cwd=fixture, env=env)
        if strict.returncode != 0 or "Check complete" not in strict.stdout:
            fail("Configured CLI scan failed.", strict.stdout)

    print("Packaged CLI smoke test passed.")


if __name__ == "__main__":
    main()
