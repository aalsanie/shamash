#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Check the V1 release coordinates and the exact formula planned by Distroplane."""
import argparse
import hashlib
import json
from pathlib import Path

from verification_support import ROOT, project_version


def require(condition, message):
    if not condition:
        raise ValueError(message)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--plan", type=Path, help="Immutable JSON plan emitted by distroplane plan")
    parser.add_argument("--local-formula", type=Path, help="Write the planned Homebrew formula using the tested ZIP's local URL")
    args = parser.parse_args()
    version = project_version()
    archive = ROOT / f"shamash-cli/build/distributions/shamash-{version}.zip"
    url = f"https://github.com/aalsanie/shamash/releases/download/v{version}/shamash-cli-{version}.zip"
    cfg = json.loads((ROOT / "distroplane.json").read_text(encoding="utf-8"))
    release = cfg["release"]
    require(release["id"] == f"shamash-{version}" and
            (ROOT / release["artifacts"]["cli"]["source"]).resolve() == archive, f"Align distroplane.json with {version}")
    manifest = cfg["destinations"]["homebrew"]["options"]["manifest"]
    require(manifest["version"] == version and manifest["url"] == url, "Wrong public release URL or version in distroplane.json")
    print(f"Distribution configuration matches Shamash {version}.")
    if args.plan is None:
        if args.local_formula:
            parser.error("--local-formula requires --plan")
        return
    plan = json.loads(args.plan.read_bytes())
    artifact, = plan["release"]["artifacts"]
    operation, = plan["operations"]
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    payload = operation["providerPayload"]
    require(plan["release"]["id"] == f"shamash-{version}" and artifact["name"] == "cli" and
            artifact["digest"] == payload["artifactDigest"] == "sha256:" + digest and
            archive.stat().st_size == artifact["size"] == payload["artifactSize"], "Plan does not bind the packaged V1 CLI")
    formula = payload["content"]
    require(operation["targetId"] == "homebrew" and payload["path"] == "Formula/shamash.rb" and
            payload["mode"] == "pull-request" and
            payload["pullRequest"]["repository"] == "aalsanie/homebrew-tap", "Unexpected Homebrew destination")
    require(hashlib.sha256(formula.encode()).hexdigest() == payload["contentSha256"], "Planned formula digest differs")
    for line in (f'  url "{url}"', f'  version "{version}"', f'  sha256 "{digest}"',
                 '  depends_on "openjdk@17"', '  license "AGPL-3.0-only"'):
        require(line in formula.splitlines(), f"Expected formula field {line.strip()}")
    if args.local_formula:
        args.local_formula.parent.mkdir(parents=True, exist_ok=True)
        args.local_formula.write_text(formula.replace(f'  url "{url}"', f'  url "{archive.as_uri()}"'),
                                      encoding="utf-8", newline="\n")
    print(f"homebrew binds the {archive.stat().st_size}-byte CLI. SHA-256 {digest}.")


if __name__ == "__main__":
    main()
