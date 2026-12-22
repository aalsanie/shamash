# Policy file reference

A Shamash policy is one YAML file. It says which classes to read, how to group them into roles, which rules to apply, what to accept and what to write.

- `shamash init` creates it at `shamash/configs/asm.yml`.
- `shamash validate` checks it without scanning.
- Paths in the file are resolved against the project directory, not against the file.

New to Shamash? Start with the [README](../README.md). This page is the reference for when you edit the file by hand.

## The starter policy

This is the whole file that `shamash init` writes. It is a complete, working policy.

```yaml
version: 1
project:
  bytecode:
    roots: ["."]
    outputsGlobs:
      include: ["**/build/classes/**", "**/build/tmp/kotlin-classes/**", "**/target/classes/**", "**/out/production/**"]
      exclude: ["**/build/classes/*/test/**", "**/target/generated-sources/**"]
    jarGlobs:
      include: []
      exclude: ["**/*-sources.jar", "**/*-javadoc.jar", "**/.gradle/**", "**/.m2/**"]
  scan: { scope: PROJECT_ONLY, followSymlinks: false, maxClasses: 50000, maxJarBytes: null, maxClassBytes: null }
  validation: { unknownRule: ERROR }
roles: {}
analysis:
  graphs: { enabled: true, granularity: PACKAGE, includeExternalBuckets: false }
  hotspots: { enabled: true, topN: 10, includeExternal: false }
  scoring:
    enabled: false
    model: V1
    godClass: { enabled: false, weights: null, thresholds: null }
    overall: { enabled: false, weights: null, thresholds: null }
rules:
  - { type: graph, name: noCycles, roles: null, enabled: true, severity: ERROR, params: {} }
exceptions: []
baseline: { mode: VERIFY, path: ".shamash/baseline/asm-baseline.json" }
export: { enabled: true, outputDir: ".shamash/out/asm", formats: [SARIF, JSON], overwrite: true }
```

| Key | What it controls |
| --- | --- |
| `version` | The format of the file. Always `1`. |
| [`project`](#which-classes-are-read) | Which compiled classes are read. |
| [`roles`](#roles) | Names for groups of classes, such as layers. |
| [`rules`](#rules) | What is checked. |
| [`exceptions`](#exceptions) | Findings you allow on purpose. |
| [`baseline`](#baseline) | Findings that already existed when you adopted Shamash. |
| [`analysis`](#analysis) | How the dependency graph is built, plus optional metrics. |
| [`export`](#export) | Reports and data files. |

All eight keys must be present, and a key that Shamash does not know is an error. `roles: {}`, `rules: []` and `exceptions: []` are valid.

Most projects only ever edit `roles`, `rules` and `exceptions`.

## Which classes are read

Shamash reads compiled classes. `project.bytecode` tells it where they are.

```yaml
project:
  bytecode:
    roots: ["."]
    outputsGlobs:
      include: ["**/build/classes/**", "**/target/classes/**"]
      exclude: ["**/build/classes/*/test/**"]
    jarGlobs:
      include: []
      exclude: []
```

| Key | Meaning |
| --- | --- |
| `roots` | Directories to search. `"."` is the project directory, which also covers every module of a multi-module build. A root that does not exist is skipped. |
| `outputsGlobs.include` | Patterns for **directories** that hold class files. Every `.class` file under a matching directory is read. |
| `outputsGlobs.exclude` | Patterns for directories and class files to skip inside them. |
| `jarGlobs.include` | Patterns for JAR files to read. `[]` reads no JAR. |
| `jarGlobs.exclude` | Patterns for JAR files to skip. |

Patterns are matched against the path relative to the project directory, with `/` as the separator on every platform:

| Pattern | Matches |
| --- | --- |
| `*` | Any characters within one path segment. |
| `?` | One character within a path segment. |
| `**` | Any characters, across segments. `**/` also matches no directory at all. |

A pattern that does not start with `/` matches at any depth, so `build/classes/**` and `**/build/classes/**` are the same. Matching is case-sensitive. Braces and brackets have no special meaning.

Three things to know:

- **Every class must be found once.** If the same class is found twice, for example in `build/classes` and again in the project's own JAR under `build/libs`, the scan reports `Duplicate bytecode definition` and ends incomplete with exit code `3`. Scan class directories or JARs, not both.
- **Test classes are skipped by folder.** `**/build/classes/*/test/**` skips what Gradle compiles from the `test` source set, such as `build/classes/java/test`. Maven's `target/test-classes` is not among the included directories. Another test source set needs its own pattern, for example `**/build/classes/*/integrationTest/**`.
- **Production packages named `generated` are included.** Exclude a specific output directory only if its classes should be outside the policy.

### Limits and scope

```yaml
  scan:
    scope: PROJECT_ONLY
    followSymlinks: false
    maxClasses: 50000
    maxJarBytes: null
    maxClassBytes: null
```

| Key | Meaning |
| --- | --- |
| `scope` | `PROJECT_ONLY` reads classes found inside the project directory. `ALL_SOURCES` also reads classes under roots that lie outside it. `PROJECT_WITH_EXTERNAL_BUCKETS` is deprecated: it reads the same classes as `PROJECT_ONLY`, and validation reports a warning. |
| `followSymlinks` | Whether symbolic links are followed while searching. |
| `maxClasses` | Largest number of classes to read. When the project has more, the scan ends incomplete with exit code `3`. `null` means no limit. |
| `maxJarBytes` | JAR files larger than this are skipped, and the scan ends incomplete. `null` means no limit. |
| `maxClassBytes` | Class files larger than this are skipped, and the scan ends incomplete. `null` means no limit. |

`scope` and `followSymlinks` must be present. A limit that is left out means no limit.

`shamash scan` can override each of these for one run; see the [command line reference](cli.md#options).

## Roles

A role is a name for a group of classes, usually a layer. Rules such as `arch.forbiddenRoleDependencies` are written in terms of roles.

```yaml
roles:
  api:
    priority: 30
    description: "HTTP entry points"
    match:
      anyOf:
        - { packageContainsSegment: "api" }
        - { classNameEndsWith: "Controller" }
  domain:
    priority: 20
    match: { packageRegex: '^orders\.domain(\..*)?$' }
  storage:
    priority: 10
    match:
      allOf:
        - { packageContainsSegment: "storage" }
        - { not: { classNameEndsWith: "Test" } }
```

| Matcher | A class matches when |
| --- | --- |
| `packageContainsSegment: "api"` | one segment of its package is exactly `api`: `orders.api` and `orders.api.v2` match, `orders.apiclient` does not. |
| `packageRegex: '...'` | the regular expression is found in its package name. Anchor it with `^` and `$` to match the whole name. |
| `classNameEndsWith: "Controller"` | its simple name ends with the text. A nested class is named `Outer$Inner`. |
| `annotation: "org.springframework.stereotype.Service"` | the class carries exactly this annotation. |
| `annotationPrefix: "org.springframework.web.bind.annotation."` | the class carries an annotation whose name starts with the text. |
| `anyOf: [...]` | at least one of the listed matchers matches. |
| `allOf: [...]` | every listed matcher matches. |
| `not: {...}` | the given matcher does not match. |

Each `match` holds exactly one matcher; combine several with `anyOf` and `allOf`.

- **A class gets one role.** Roles are tried from the highest `priority` (0 to 100) to the lowest, and the first match wins. Two roles with the same priority are tried in alphabetical order.
- **A class that matches no role has none.** Rules that name roles ignore it.
- Matchers are case-sensitive. Annotations are read from the class itself, not from its methods, fields or supertypes.
- `description` is optional and only appears in the exported data.

Write regular expressions in single quotes. In double quotes YAML needs every backslash twice: `"^orders\\.domain$"`.

To check which class got which role, [export `roles.json`](#data-files) and read it.

## Rules

Each entry of `rules` switches on one rule. The [rules reference](rules.md) lists all 18 with their parameters.

```yaml
rules:
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    scope:
      excludePackages: ['^orders\.legacy(\..*)?$']
    params:
      direction: direct
      forbidden:
        domain: [storage, api]
```

| Key | Required | Meaning |
| --- | --- | --- |
| `type`, `name` | yes | Together they name the rule: `arch` and `forbiddenRoleDependencies` make `arch.forbiddenRoleDependencies`. |
| `enabled` | yes | `false` keeps the entry in the file without running it. |
| `severity` | yes | `ERROR`, `WARNING` or `INFO`, in capitals. Decides whether a finding reaches `--fail-on`. |
| `roles` | no | `null` or absent checks every class. A list such as `[domain, storage]` runs the rule once per role. For transitive dependencies, these are starting roles. Intermediate roles remain visible. |
| `scope` | no | Narrows the classes the rule looks at. See below. |
| `params` | no | The rule's own settings. |

A rule that lists roles reports under the id `type.name.role`, for example `metrics.maxMethodsPerClass.domain`. Its limits apply to each role separately.

`scope` filters by role, package and file. A class must pass all the filters that are present:

| Key | Keeps a class when |
| --- | --- |
| `includeRoles` / `excludeRoles` | its role is in the list / is not in the list. |
| `includePackages` / `excludePackages` | one of the regular expressions is found / none is found in its package name. |
| `includeGlobs` / `excludeGlobs` | one of the patterns matches / none matches its class file path, such as `build/classes/java/main/orders/api/OrderController.class`. |

The same rule may appear once without roles and once per role, not twice for the same target.

`project.validation.unknownRule` decides what happens when an entry names a rule that does not exist: `ERROR` stops with exit code `2`, `WARN` prints a warning and skips the rule, `IGNORE` skips it silently.

## Exceptions

An exception removes findings you have decided to allow. Use it for a deliberate, documented decision; use the [baseline](#baseline) to accept everything that already exists.

```yaml
exceptions:
  - id: orders-storage-cycle
    enabled: true
    reason: "Tracked in ORD-412: the storage port moves into the domain."
    match:
      ruleId: graph.noCycles
      packageRegex: '^orders\.domain$'
```

`id`, `enabled`, `reason` and `match` are required. `match` needs at least one of these keys, and a finding must satisfy all the keys that are present:

| Key | Matches a finding when |
| --- | --- |
| `ruleId` | its rule id is exactly this, for example `graph.noCycles` or `metrics.maxMethodsPerClass.domain`. |
| `ruleType` + `ruleName` | it comes from this rule, with or without a role. Give both keys together. |
| `roles` | its rule id ends with one of these roles. Findings of rules without roles never match. |
| `classNameRegex` | the regular expression is found in the name of its class, such as `orders.domain.OrderPolicy`. |
| `packageRegex` | the regular expression is found in the package of its class. |
| `classInternalName` | its class is exactly this, written with slashes: `orders/domain/OrderPolicy`. Only the two `arch.*Packages` rules, the two `api.forbidden*` rules and the two per-class `metrics` rules record it; `classNameRegex` works for every rule. |
| `glob` | the pattern matches its class file path. For a class read from a JAR, that is the path of the JAR, `!/` and the entry: `build/libs/app.jar!/orders/domain/OrderPolicy.class`. |
| `originPathRegex` | the regular expression is found in its class file path. For an `origin.allowOnlyRoot` finding on a class in a JAR, it is found in the path of the JAR alone: `build/libs/app.jar`. |

The class of a finding is the one printed after `::` in the scan output. Rules that report one finding for the whole project, such as `graph.maxCycles`, attach it to the first class in alphabetical order, so match those by `ruleId` alone.

A finding removed by an exception is not printed, not counted and not written to the reports.

## Baseline

The baseline is a file that lists the findings a project already had. With it, a scan reports only what is new.

```yaml
baseline: { mode: VERIFY, path: ".shamash/baseline/asm-baseline.json" }
```

| Mode | What a scan does |
| --- | --- |
| `VERIFY` | Hides the findings listed in the file and prints how many it accepted. While the file does not exist, every finding is reported. The scan never changes the file. |
| `NONE` | Reports every finding. `path` is optional for scans. Set it before creating a baseline. |
| `GENERATE` | Reports every finding, then replaces the file with them. Use `shamash baseline create` instead: it writes the file once and leaves the policy in `VERIFY`. |

Choose the command that matches your intent.

| To | Run |
| --- | --- |
| Accept all current findings for the first time | `shamash baseline create` |
| Remove resolved entries and keep new findings visible | `shamash baseline prune` |
| Replace an existing baseline and accept all current findings | `shamash baseline create --force` |

Commit the baseline file with the policy. The file holds one entry per accepted finding. An entry is a fingerprint. For a rule that compares a number with a limit (`graph.max…`, `metrics.max…` and `api.maxPublicTypes`), the accepted number follows the fingerprint.

```json
{
  "version": 2,
  "fingerprints": [
    "0435f734cd7c2f367ca346ca62122a77eae18e6db5fb621a23dc1983248d5439:61",
    "f282324a55b5613202f6ba51026f08948351d8970f5d05b411e8f50ab50aa092",
    "f4f232d22e5e1964b1b8e31afa3d883873bccd41fa4a51b70b1392b967dc8752"
  ]
}
```

How findings are recognized:

- A finding is identified by its rule, its severity, its class file path, class, member and details, such as the class that is depended on. The message text does not matter. When one of them changes, the finding is reported again.
- A finding over a limit is accepted up to its number. A class accepted with 61 methods passes with 61 or fewer and is reported with 62. Changing the limit keeps it accepted. Changing the severity of the rule reports it again.
- A dependency that breaks a layer rule is one finding per pair of classes. An accepted class that starts to use another class of the forbidden layer is reported. One that stops using a class is not.
- For packages, graphs and transitive role paths, the representative class can change without reopening the finding. Each dependency in a cycle has its own identity. A coupling limit is accepted for its package, up to the accepted number. Adding a new edge to an accepted cycle can produce a new finding.
- Fixed violations stay accepted until removed. After compiling the same modules, run [`shamash baseline prune`](cli.md#baseline-prune). It removes resolved entries and lowers each accepted number to the current one. New violations remain visible.

A baseline written by an earlier Shamash version identifies findings differently. A scan reports every finding, names the file and stops with exit code `3`. Review the findings, then replace the file with `shamash baseline create --force`.

`path` ends in `.json`. A path without that ending is treated as a directory, and the file becomes `baseline.json` inside it.

## Analysis

`analysis.graphs` defines the dependency graph that the four `graph.*` rules check:

```yaml
analysis:
  graphs: { enabled: true, granularity: PACKAGE, includeExternalBuckets: false }
```

| Key | Meaning |
| --- | --- |
| `granularity` | What a node of the graph is. `PACKAGE`: one node per package. `CLASS`: one node per class. `MODULE` groups packages below `moduleRoot`, or below the inferred common package when the root is omitted. With classes in `com.acme.shop.orders.domain` and `com.acme.shop.billing.api`, the nodes are `com.acme.shop.orders` and `com.acme.shop.billing`. It is not a build module. |
| `moduleRoot` | Optional for `MODULE` only. Set it to a package such as `com.acme.shop` to keep group boundaries stable when other packages appear. Packages outside that root use their first segment. Without a root, unrelated classes can change the grouping and hide cycles. |
| `includeExternalBuckets` | `true` adds one node per package of classes that were not scanned, such as `java.util`. `false` leaves those dependencies out. |
| `enabled` | Whether the graph is part of the analysis summary and data files. The `graph.*` rules run either way. |

`hotspots` and `scoring` produce data, never findings, and never change the exit code:

- `hotspots` ranks classes and packages by fan-in, fan-out, package spread and method count. `topN` (1 to 500) is the number of entries per metric.
- `scoring` gives each class a god-class score and each package an overall score between 0 and 1. `weights: null` and `thresholds: null` use the built-in values; `shamash init --preset reference --stdout` prints a policy with scoring switched on.

Print the graph and the hotspots with `shamash scan --print-analysis-summary`, or export them as shown below.

## Export

```yaml
export:
  enabled: true
  outputDir: ".shamash/out/asm"
  formats: [SARIF, JSON]
  overwrite: true
```

| Format | File | Use |
| --- | --- | --- |
| `SARIF` | `shamash-report.sarif.json` | Code scanning tools. |
| `JSON` | `shamash-report.json` | Scripts. |
| `HTML` | `shamash-report.html` | Reading in a browser. |
| `XML` | `shamash-report.xml` | Tools that read XML. |

- Reports are written when a scan completes, that is with exit code `0` or `4`. An incomplete scan (exit code `3`) writes nothing and leaves the earlier reports in place.
- Each scan replaces the reports of the previous one, including files of formats that are no longer listed.
- `overwrite: false` keeps existing reports: when the directory already holds one, the scan writes nothing.
- `outputDir` may not be the project directory or one of its parents. A file named `.shamash-publish-lock` appears next to it; it guards against two scans writing at once and can be ignored.
- `enabled: false` writes nothing; `outputDir` and `formats` are then not needed.

### Data files

`artifacts` adds data files to the same directory. Leave it out to write only the reports.

```yaml
export:
  enabled: true
  outputDir: ".shamash/out/asm"
  formats: [SARIF, JSON]
  overwrite: true
  artifacts:
    facts: { enabled: true, format: JSONL_GZ }
    roles: { enabled: true }
    rulePlan: { enabled: true }
    analysis: { enabled: true, graphs: true, hotspots: true, scoring: false }
```

| Key | File | Contents |
| --- | --- | --- |
| `facts` | `facts.jsonl.gz`, or `facts.json` with `format: JSON` | Every class, method, field and dependency that was read. Query it with [`shamash facts`](cli.md#facts). |
| `roles` | `roles.json` | Each role with the classes it matched, and the number of classes without a role. |
| `rulePlan` | `rule-plan.json` | Each rule that ran, with its id, roles and scope. |
| `analysis` | `analysis-graphs.json`, `analysis-hotspots.json`, `analysis-scores.json` | The dependency graph, the hotspots and the scores. Summarize them with [`shamash analysis`](cli.md#analysis). |

Each `analysis` flag needs the matching part of [`analysis`](#analysis) to be enabled. The starter policy has scoring switched off, hence `scoring: false` above.

## What to commit

| Path | Commit it? |
| --- | --- |
| `shamash/configs/asm.yml` | Yes. It is the policy. |
| `.shamash/baseline/asm-baseline.json` | Yes. It is the accepted debt. |
| `.shamash/out/` | No. Reports are rebuilt by every scan. Add it to `.gitignore`. |
