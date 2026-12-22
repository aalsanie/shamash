#!/usr/bin/env python3
# Copyright 2025-2026 @aalsanie. SPDX-License-Identifier: AGPL-3.0-only

import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import xml.etree.ElementTree as ET
import zipfile

MODULES = ("shamash-artifacts", "shamash-export", "shamash-asm-core")
BUILD_TOOLS = ("shamash-cli", "shamash-gradle-plugin", "shamash-maven-plugin")
GROUP = "io.github.aalsanie"
GROUP_PATH = "io/github/aalsanie"
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
LICENSE_NAME = "GNU Affero General Public License, Version 3"
LICENSE_URL = "https://www.gnu.org/licenses/agpl-3.0.html"
SOURCE_BASE = "https://github.com/aalsanie/shamash/tree/v"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_signature(artifact, fingerprint):
    require(re.fullmatch(r"(?:[0-9A-F]{40}|[0-9A-F]{64})", fingerprint), "Expected a full signing-key fingerprint")
    signature = artifact.with_name(artifact.name + ".asc")
    require(signature.is_file() and signature.stat().st_size > 0, f"Missing/empty signature: {artifact}")
    result = subprocess.run(
        ["gpg", "--batch", "--no-auto-key-retrieve", "--status-fd", "1", "--verify", str(signature), str(artifact)],
        capture_output=True, text=True, check=False,
    )
    statuses = [line.split()[1:] for line in result.stdout.splitlines() if line.startswith("[GNUPG:] ")]
    rejected = {"BADSIG", "ERRSIG", "EXPSIG", "EXPKEYSIG", "REVKEYSIG", "KEYEXPIRED", "SIGEXPIRED", "NO_PUBKEY", "FAILURE"}
    require(result.returncode == 0 and not any(row and row[0] in rejected for row in statuses), f"Invalid signature: {artifact}")
    valid = [row for row in statuses if row and row[0] == "VALIDSIG"]
    require(len(valid) == 1 and len(valid[0]) >= 10, f"Missing/unexpected valid signature status: {artifact}")
    row = valid[0]
    signers = {row[1]}
    if len(row) >= 11:
        signers.add(row[10])  # Primary-key fingerprint when a signing subkey was used.
    require(fingerprint in signers, f"Unexpected signing key: {artifact}")


def verify_license_pom(pom):
    require(pom.findtext("m:licenses/m:license/m:name", namespaces=NS) == LICENSE_NAME, "Incorrect POM license name")
    require(pom.findtext("m:licenses/m:license/m:url", namespaces=NS) == LICENSE_URL, "Incorrect POM license URL")


def source_url(version):
    root = Path(__file__).resolve().parents[1]
    try:
        result = subprocess.run(
            ["git", "rev-parse", "--verify", "HEAD"],
            cwd=root, capture_output=True, text=True, check=False,
        )
    except OSError:
        return SOURCE_BASE + version
    revision = result.stdout.strip()
    if result.returncode == 0 and re.fullmatch("[0-9a-f]{40}", revision):
        return "https://github.com/aalsanie/shamash/tree/" + revision
    return SOURCE_BASE + version


def verify_license_payload(archive, version, expected_license):
    names = set(archive.namelist())
    for path in ("META-INF/LICENSE", "META-INF/SOURCE", "META-INF/THIRD_PARTY_NOTICES.md", "META-INF/LICENSES/ASM-BSD-3-Clause.txt", "META-INF/LICENSES/SLF4J-MIT.txt"):
        require(path in names, f"Missing archive licensing metadata: {path}")
    require(archive.read("META-INF/LICENSE") == expected_license, "Incorrect archive license bytes")
    require(archive.read("META-INF/SOURCE").decode("utf-8").strip() == source_url(version), "Incorrect archive source URL")
    require(bool(archive.read("META-INF/THIRD_PARTY_NOTICES.md").strip()), "Empty third-party notices")


def verify_maven_descriptor(xml, version):
    descriptor = ET.fromstring(xml)
    require(descriptor.findtext("version") == version, "Wrong Maven plugin descriptor version")
    goals = sorted(goal.text or "" for goal in descriptor.findall("mojos/mojo/goal"))
    expected = ["baseline", "check", "init"]
    require(goals == expected, f"Expected Maven goals {expected}, found {goals}")


def verify(repository, version, signed=False, signer_fingerprint=None, build_tools=False):
    if signed:
        require(signer_fingerprint is not None, "--signed requires --signer-fingerprint")
        signer_fingerprint = signer_fingerprint.replace(" ", "").upper()
    expected_license = (Path(__file__).resolve().parents[1] / "LICENSE").read_bytes()
    group_dir = repository / GROUP_PATH
    require(group_dir.is_dir(), f"Publication directory not found: {group_dir}")
    directories = {p.name for p in group_dir.iterdir() if p.is_dir()}
    with_tools = set(MODULES + BUILD_TOOLS) | {"shamash"}  # Gradle marker group
    if build_tools or directories != set(MODULES):
        require(directories == with_tools, "Unexpected or missing build-tool publications")
        verify_gradle_marker(group_dir, version, signer_fingerprint if signed else None)
        modules = MODULES + BUILD_TOOLS
    else:
        modules = MODULES
    for module in modules:
        directory = group_dir / module / version
        stem = f"{module}-{version}"
        primary = [directory / f"{stem}{suffix}" for suffix in (".pom", ".module", ".jar", "-sources.jar", "-javadoc.jar")]
        for artifact in primary:
            require(artifact.is_file() and artifact.stat().st_size > 0, f"Missing/empty artifact: {artifact}")
            for algorithm in ("md5", "sha1"):
                checksum = artifact.with_name(artifact.name + "." + algorithm)
                expected = hashlib.new(algorithm, artifact.read_bytes()).hexdigest()
                require(checksum.is_file() and checksum.read_text().strip() == expected, f"Invalid {algorithm}: {artifact}")
            if signed:
                verify_signature(artifact, signer_fingerprint)

        pom = ET.parse(primary[0]).getroot()
        verify_license_pom(pom)
        require(pom.findtext("m:groupId", namespaces=NS) == GROUP, f"Wrong group: {module}")
        require(pom.findtext("m:version", namespaces=NS) == version, f"Wrong version: {module}")
        require(pom.findtext("m:artifactId", namespaces=NS) == module, f"Wrong artifact: {module}")
        required_metadata = (
            "name", "description", "url", "licenses/license/name", "licenses/license/url",
            "developers/developer/id", "developers/developer/name", "scm/connection", "scm/developerConnection", "scm/tag",
        )
        for path in required_metadata:
            require(pom.findtext("/".join("m:" + part for part in path.split("/")), namespaces=NS), f"Missing POM {path}: {module}")
        require(pom.findtext("m:scm/m:tag", namespaces=NS) == f"v{version}", f"Wrong SCM tag: {module}")
        dependencies = {}
        for dep in pom.findall("m:dependencies/m:dependency", NS):
            group = dep.findtext("m:groupId", namespaces=NS) or ""
            artifact = dep.findtext("m:artifactId", namespaces=NS)
            dependency_version = dep.findtext("m:version", namespaces=NS) or ""
            require(not dependency_version.endswith("-SNAPSHOT"), f"Snapshot dependency: {artifact}")
            if group == GROUP:
                require(dependency_version == version and artifact in modules, f"Unaligned dependency: {module} -> {artifact}")
            require("intellij" not in group.lower(), f"IntelliJ dependency: {module} -> {group}")
            dependencies[(group, artifact)] = dep.findtext("m:scope", namespaces=NS) or "compile"
        if module in ("shamash-export", "shamash-asm-core"):
            require(dependencies.get((GROUP, "shamash-artifacts")) == "compile", f"Missing API contracts: {module}")
        if module == "shamash-maven-plugin":
            require(pom.findtext("m:packaging", namespaces=NS) == "maven-plugin", "Missing Maven plugin packaging")
            require(dependencies.get((GROUP, "shamash-cli")) == "runtime", "Missing Maven CLI runtime")
        if module == "shamash-cli":
            require(dependencies.get((GROUP, "shamash-asm-core")) == "runtime", "Missing CLI analysis runtime")
        if module == "shamash-asm-core":
            require(dependencies.get((GROUP, "shamash-export")) == "runtime", "Exporter implementation scope changed")
            for api in (("org.ow2.asm", "asm"), ("com.fasterxml.jackson.core", "jackson-databind")):
                require(dependencies.get(api) == "compile", f"Missing API dependency: {api}")

        metadata = json.loads(primary[1].read_text(encoding="utf-8"))
        component = metadata["component"]
        require((component["group"], component["module"], component["version"]) == (GROUP, module, version), f"Wrong Gradle coordinates: {module}")
        variants = {v["name"]: v for v in metadata["variants"]}
        api_deps = {(d["group"], d["module"]) for d in variants["apiElements"].get("dependencies", [])}
        if module in ("shamash-export", "shamash-asm-core"):
            require((GROUP, "shamash-artifacts") in api_deps, f"Missing Gradle API contract: {module}")
        if module == "shamash-asm-core":
            require({("org.ow2.asm", "asm"), ("com.fasterxml.jackson.core", "jackson-databind")} <= api_deps, "Missing Gradle API dependencies")
        require(variants["apiElements"]["attributes"]["org.gradle.jvm.version"] == 17, f"Wrong target JVM: {module}")
        for variant in variants.values():
            for dependency in variant.get("dependencies", []):
                if dependency["group"] == GROUP:
                    require(dependency["module"] in modules and dependency["version"].get("requires") == version, f"Unaligned Gradle dependency: {module}")
                require("intellij" not in dependency["group"].lower(), f"IntelliJ Gradle dependency: {module}")

        with zipfile.ZipFile(primary[2]) as jar:
            verify_license_payload(jar, version, expected_license)
            names = jar.namelist()
            if module == "shamash-gradle-plugin":
                require(jar.read("io/shamash/gradle/version.txt").decode().strip() == version, "Wrong Gradle CLI runtime version")
                require("META-INF/gradle-plugins/io.github.aalsanie.shamash.properties" in names, "Missing Gradle plugin descriptor")
            if module == "shamash-maven-plugin":
                verify_maven_descriptor(jar.read("META-INF/maven/plugin.xml"), version)
            manifest = jar.read("META-INF/MANIFEST.MF").decode()
            require(f"Implementation-Version: {version}" in manifest, f"Missing runtime version: {module}")
            require("META-INF/LICENSE" in names, f"Missing license: {module}")
            classes = [name for name in names if name.endswith(".class")]
            require(classes, f"No classes: {module}")
            for name in classes:
                magic, _, major = struct.unpack(">IHH", jar.read(name)[:8])
                require(magic == 0xCAFEBABE and major <= 61, f"Non-Java-17 bytecode: {module}/{name}")
                require(not name.startswith(("com/intellij/", "org/jetbrains/kotlin/", "org/objectweb/asm/")), f"Bundled dependency: {name}")
            if module == "shamash-asm-core":
                resources = (
                    "META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider",
                    "shamash/asm/schema/v1/shamash-asm.schema.json",
                    "shamash/asm/schema/v1/shamash-asm.discovery.yml",
                )
                for resource in resources:
                    require(resource in names, f"Missing runtime resource: {resource}")
        with zipfile.ZipFile(primary[3]) as jar:
            verify_license_payload(jar, version, expected_license)
            require(any(n.endswith((".kt", ".java")) for n in jar.namelist()), f"Empty sources: {module}")
        with zipfile.ZipFile(primary[4]) as jar:
            verify_license_payload(jar, version, expected_license)
            require("index.html" in jar.namelist() and len([n for n in jar.namelist() if n.endswith(".html")]) > 5, f"Missing generated API reference: {module}")
        print(f"Verified {GROUP}:{module}:{version}")


def verify_gradle_marker(group_dir, version, fingerprint):
    marker = "io.github.aalsanie.shamash.gradle.plugin"
    path = group_dir / "shamash" / marker / version / f"{marker}-{version}.pom"
    pom = ET.parse(path).getroot()
    verify_license_pom(pom)
    for field, expected in (("groupId", GROUP + ".shamash"), ("artifactId", marker), ("version", version), ("packaging", "pom")):
        require(pom.findtext("m:" + field, namespaces=NS) == expected, f"Wrong Gradle marker {field}")
    deps = pom.findall("m:dependencies/m:dependency", NS)
    require(len(deps) == 1, "Expected one marker implementation dependency")
    for field, expected in (("groupId", GROUP), ("artifactId", "shamash-gradle-plugin"), ("version", version)):
        require(deps[0].findtext("m:" + field, namespaces=NS) == expected, f"Wrong marker dependency {field}")
    if fingerprint:
        verify_signature(path, fingerprint)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("repository", type=Path)
    parser.add_argument("version")
    parser.add_argument("--signed", action="store_true", help="Also verify OpenPGP signatures using the local GnuPG keyring")
    parser.add_argument("--build-tools", action="store_true", help="Require the CLI runtime, build plugins and Gradle marker")
    parser.add_argument("--signer-fingerprint", help="Full primary/signing-key fingerprint required with --signed")
    args = parser.parse_args()
    verify(args.repository.resolve(), args.version, args.signed, args.signer_fingerprint, args.build_tools)
