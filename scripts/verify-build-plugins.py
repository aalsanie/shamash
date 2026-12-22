#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Exercise the published Gradle marker and Maven goals in independent JVM projects."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from xml.sax.saxutils import escape

from verification_support import ROOT, project_version


def run(project, command, succeeds=True, contains=None):
    result = subprocess.run(command, cwd=project, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, encoding="utf-8", errors="replace")
    if (result.returncode == 0) != succeeds or (contains and contains not in result.stdout):
        raise RuntimeError(f"{command} returned {result.returncode}\n{result.stdout[-14000:]}")
    print(f"{project.name} {command[-1]}: exit {result.returncode}" + (f", found {contains!r}" if contains else ""), flush=True)


def gradle_project(project, repository, version, provider_jar, plugins_from):
    if repository is None:
        plugin_repos = "gradlePluginPortal()" if plugins_from == "portal" else "mavenCentral()"
        repos = "mavenCentral()"
    else:
        # Bind all Shamash components to the candidate and resolve third-party dependencies from Central.
        repos = f"""exclusiveContent {{
      forRepository {{ maven {{ url = uri("{repository.as_uri()}") }} }}
      filter {{ includeGroupByRegex("io[.]github[.]aalsanie([.].*)?") }}
    }}
    mavenCentral()"""
        plugin_repos = repos
    (project / "settings.gradle.kts").write_text(
        f'pluginManagement {{ repositories {{ {plugin_repos} }} }}\nrootProject.name = "gradle-consumer"\n')
    (project / "build.gradle.kts").write_text(f"""plugins {{
    id("io.github.aalsanie.shamash") version "{version}"
    java
}}
repositories {{ {repos} }}
dependencies {{ add("shamashRules", files(uri("{provider_jar.as_uri()}"))) }}
shamash {{
    configFile.set(layout.projectDirectory.file("architecture rules/policy.yml"))
    registry.set("team")
}}
""")
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    command = [str(wrapper), "--configuration-cache", "--console=plain", "--max-workers=2"]
    if repository is None:
        command.extend(["--gradle-user-home", str(project.parent / "gradle-cache")])
    return command, "shamashInit", "check", ["shamashBaseline"], ["shamashBaseline", "--replace"]


def maven_project(project, repository, version, cache):
    plugin_repo = (f"<pluginRepositories><pluginRepository><id>candidate</id><url>{escape(repository.as_uri())}</url>"
                   "</pluginRepository></pluginRepositories>") if repository else ""
    (project / "pom.xml").write_text(f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>orders</artifactId><version>1</version>
  <properties><maven.compiler.release>17</maven.compiler.release></properties>
  {plugin_repo}
  <build><plugins>
    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version></plugin>
    <plugin><groupId>io.github.aalsanie</groupId><artifactId>shamash-maven-plugin</artifactId><version>{version}</version>
      <configuration><configFile>${{project.basedir}}/architecture rules/policy.yml</configFile><registry>team</registry></configuration>
      <dependencies><dependency><groupId>example.shamash</groupId><artifactId>team-rules</artifactId><version>1.0.0</version></dependency></dependencies>
      <executions><execution><goals><goal>check</goal></goals></execution></executions>
    </plugin>
  </plugins></build>
</project>""")
    settings = project / "settings.xml"
    settings.write_text("<settings/>")
    maven = shutil.which("mvn")
    if not maven:
        raise RuntimeError("Install Maven 3.9+ and use a JDK 17+ to verify the build plugins.")
    command = [maven, "-B", "-ntp", "-s", str(settings), "-gs", str(settings), f"-Dmaven.repo.local={cache}"]
    baseline = ["compile", "shamash:baseline"]
    return command, "shamash:init", "verify", baseline, [*baseline, "-Dshamash.replaceBaseline=true"]


def exercise(project, command, init, check, baseline, replace):
    src = project / "src/main/java/example"
    (src / "domain").mkdir(parents=True)
    (src / "storage").mkdir()
    domain = src / "domain/OrderPolicy.java"
    domain.write_text("package example.domain; public class OrderPolicy { example.storage.JdbcOrders storage; }")
    (src / "storage/JdbcOrders.java").write_text("package example.storage; public class JdbcOrders {}")
    config = project / "architecture rules/policy.yml"
    run(project, [*command, check], False, init)
    run(project, [*command, init], True, "Created:")
    assert config.is_file()
    run(project, [*command, init], False, "already exists")
    policy = (ROOT / "docs/asm/domain-boundary.yml").read_text()
    rule = "  - { type: team, name: noEntryPoints, roles: null, enabled: true, severity: ERROR, params: { role: domain } }\n"
    policy = policy.replace("exceptions: []", rule + "exceptions: []").replace("baseline: { mode: VERIFY", "baseline: { mode: NONE")
    assert rule in policy and "baseline: { mode: NONE" in policy
    config.write_text(policy)
    run(project, [*command, check], False, "Check failed (exit 4)")
    run(project, [*command, *baseline], True, "Baseline created")
    assert (project / ".shamash/baseline/asm-baseline.json").is_file()
    assert "baseline: { mode: VERIFY" in config.read_text()
    run(project, [*command, check], True, "1 finding accepted by the baseline")
    run(project, [*command, *baseline], False, "Baseline already exists")
    run(project, [*command, *replace], True, "Baseline created")
    run(project, [*command, check], True, "Check complete")
    domain.write_text("package example.domain; public class OrderPolicy { example.storage.JdbcOrders storage; "
                      "public static void main(String[] args) {} }")
    run(project, [*command, check], False, "team.noEntryPoints")
    domain.write_text("package example.domain; public class OrderPolicy {}")
    run(project, [*command, check], True, "Check complete")
    assert (project / ".shamash/out/asm/shamash-report.sarif.json").is_file()

    # Remove the explicit option and exercise discovery through the real build tool.
    build = project / "build.gradle.kts"
    option = '    configFile.set(layout.projectDirectory.file("architecture rules/policy.yml"))'
    if not build.exists():
        build = project / "pom.xml"
        option = "<configFile>${project.basedir}/architecture rules/policy.yml</configFile>"
    text = build.read_text()
    assert option in text
    build.write_text(text.replace(option, ""))
    run(project, [*command, check], False, init)
    default = project / "shamash/configs/asm.yaml"
    default.parent.mkdir(parents=True, exist_ok=True)
    config.rename(default)
    run(project, [*command, check], True, "Check complete")
    default.with_suffix(".yml").write_text(default.read_text())
    run(project, [*command, check], False, "More than one Shamash config")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--repository", type=Path, default=ROOT / "build/test-maven-repository")
    source.add_argument("--published", action="store_true", help="Use the public Gradle Plugin Portal and Maven Central in fresh caches")
    parser.add_argument("--plugins-from", choices=["portal", "central"], default="portal",
                        help="With --published, where Gradle resolves the plugin: the Plugin Portal or Maven Central")
    parser.add_argument("--tool", choices=["gradle", "maven", "both"], default="both")
    args = parser.parse_args()
    repository = None if args.published else args.repository.resolve()
    version = project_version()
    with tempfile.TemporaryDirectory(prefix="shamash build tools ") as tmp:
        work = Path(tmp)
        example = work / "team-rules"
        shutil.copytree(ROOT / "examples/team-rules", example, ignore=shutil.ignore_patterns("target"))
        consumer = work / "maven"
        consumer.mkdir()
        maven, init, check, baseline, replace = maven_project(consumer, repository, version, work / "maven-cache")
        # Use the candidate API even before this version is available in Central.
        settings = consumer / "settings.xml"
        if repository:
            settings.write_text(f"""<settings><profiles><profile><id>candidate</id><repositories>
          <repository><id>shamash-candidate</id><url>{escape(repository.as_uri())}</url></repository>
        </repositories></profile></profiles><activeProfiles><activeProfile>candidate</activeProfile></activeProfiles></settings>""")
        run(example, [*maven, f"-Dshamash.version={version}", "install"])
        if args.tool in ("maven", "both"):
            exercise(consumer, maven, init, check, baseline, replace)
        if args.tool in ("gradle", "both"):
            project = work / "gradle"
            project.mkdir()
            exercise(project, *gradle_project(project, repository, version, example / "target/team-rules-1.0.0.jar", args.plugins_from))


if __name__ == "__main__":
    main()
