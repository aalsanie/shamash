# Command line reference

Every `shamash` command, its options and its exit codes.

New to Shamash? Start with the [README](../README.md). To install the command, see the [quick start](../QUICK_START.md).

| Command | What it does |
| --- | --- |
| [`shamash scan`](#scan) | Check the compiled classes against the policy |
| [`shamash init`](#init) | Create the policy file |
| [`shamash validate`](#validate) | Check the policy file without scanning |
| [`shamash baseline create`](#baseline-create) | Accept the violations the code has today |
| [`shamash baseline prune`](#baseline-prune) | Remove resolved entries without accepting new findings |
| [`shamash analysis`](#analysis) | Summarize the exported dependency graph and hotspots |
| [`shamash facts`](#facts) | Query the exported classes and dependencies |
| [`shamash registry list`](#registry-list) | List the installed rule sets |
| `shamash version` | Print the version, for example `shamash-cli 1.0.0` |
| `shamash license` | Print the license and the link to the source code |

Before `scan` or a baseline operation, compile the project with `./gradlew classes` or `./mvnw compile`. Use `--project <dir>` to select a different project. Run `shamash <command> --help` for the available options.

## Exit codes

| Code | Meaning |
| --- | --- |
| `0` | The command finished. For a configured `scan`, no finding reached `--fail-on`. Discovery reports findings without enforcing them. |
| `2` | The command could not start: an unknown option, a missing or invalid policy file, or no compiled classes. |
| `3` | The check is incomplete: a class could not be read, a limit was reached, or a rule, the baseline or a report failed. Do not treat it as a pass. |
| `4` | `scan` only: at least one finding reached `--fail-on`. |

## Where the policy file is found

1. The path given with `--config`, resolved against the project directory.
2. `shamash/configs/asm.yml` in the project directory.
3. `shamash/configs/asm.yaml` in the project directory.

If both default files exist, select one with `--config`. Without an explicit choice the command names both and exits with code `2`. With neither file, `scan` runs a [discovery scan](#discovery-scan). `scan --require-config`, `validate`, `baseline create` and `baseline prune` require a policy and exit with code `2` when it is missing.

The file format is described in the [policy file reference](configuration.md).

## scan

```bash
shamash scan
shamash scan --project services/orders
shamash scan --config policies/architecture.yml --fail-on WARNING
```

```text
Shamash reported 2 findings

ERROR   graph.noCycles
        1 dependency cycle (2 findings)
        orders.domain -> orders.storage -> orders.domain
        orders.domain -> orders.storage  build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        orders.storage -> orders.domain  build/classes/java/main/orders/storage/JdbcOrders.class :: orders.storage.JdbcOrders
        Trace the return path. Look for a dependency you can remove or invert.

4 classes scanned
2 errors, 0 warnings, 0 info
Reports: /work/orders/.shamash/out/asm
Check failed (exit 4): findings reached --fail-on ERROR.
Review the findings, make the intended changes, then rerun: shamash scan
```

The CLI shows the first 20 findings. Use `--all-findings` to see the rest. The CLI and GitHub summary group related cycle dependencies within the displayed results. Each dependency still counts separately for thresholds, baselines and reports.

Findings recorded in the [baseline](#baseline-create) are not printed and not written to the reports. The scan counts them on a line of their own:

```text
No new findings from the rules evaluated against the scanned classes.
4 classes scanned
0 errors, 0 warnings, 0 info
2 findings accepted by the baseline
Reports: /work/orders/.shamash/out/asm
Check complete: the configured --fail-on ERROR threshold was not reached.
```

### Discovery scan

Without a policy file, `scan` checks the project with four built-in rules and only reports:

| Rule | Limit | Severity |
| --- | --- | --- |
| `graph.noCycles` | no cycles between packages | error |
| `metrics.maxMethodsPerClass` | 60 methods | warning |
| `metrics.maxFieldsPerClass` | 30 fields | warning |
| `metrics.maxFanOut` | 35 packages used by one package | warning |

A discovery scan writes no files and exits with code `0` whatever it finds, so `--fail-on` has no effect. Run `shamash init` to start enforcing.

### Options

| Option | Default | Meaning |
| --- | --- | --- |
| `--project <dir>` | `.` | Project directory. |
| `--config <path>` | see above | Policy file, resolved against the project directory. |
| `--require-config` | off | Stop with exit code `2` if neither default policy exists and no explicit policy was supplied. |
| `--fail-on <level>` | `ERROR` | Lowest severity that fails the check: `ERROR`, `WARNING` or `INFO`. `NONE` never fails it. |
| `--all-findings` | off | Print every finding instead of the first 20. |
| `--verbose` | off | Print the project, the policy file, the number of classes, methods, fields and dependencies read, and the number of rules run. |
| `--print-analysis-summary` | off | Print the size of the dependency graph, its cycles and the [hotspots](#analysis). |
| `--export-facts` | off | Also write the [facts file](#facts), even when the policy does not export it. Needs a policy file. |
| `--facts-format <format>` | from policy, else `JSONL_GZ` | Format for `--export-facts`: `JSONL_GZ` or `JSON`. |
| `--registry <id>` | `default` | Rule set to use. See the [registry guide](../REGISTRY_GUIDE.md). |

These options replace one value of the policy file for a single run:

| Option | Replaces |
| --- | --- |
| `--scope <scope>` | `project.scan.scope`: `PROJECT_ONLY` or `ALL_SOURCES` |
| `--follow-symlinks <true\|false>` | `project.scan.followSymlinks` |
| `--max-classes <n>` | `project.scan.maxClasses` |
| `--max-jar-bytes <n>` | `project.scan.maxJarBytes` |
| `--max-class-bytes <n>` | `project.scan.maxClassBytes` |

Three deprecated forms are still accepted: `--print-findings` behaves like `--all-findings`, `--include-facts` has no effect, and `--scope PROJECT_WITH_EXTERNAL_BUCKETS` reads the same classes as `PROJECT_ONLY`.

### When no classes are found

```text
No compiled JVM classes found. In /work/orders, run gradle classes. If you already built the project, check the configured class directories and JAR patterns.
Then retry: shamash scan
```

Build the project, or adjust `project.bytecode` in the [policy file](configuration.md#which-classes-are-read).

## init

```bash
shamash init
shamash init --preset spring
shamash init --path policies/architecture.yml
```

```text
Created: /work/orders/shamash/configs/asm.yml
Preset : starter
```

| Preset | Contents |
| --- | --- |
| `starter` (default) | One rule: no cycles between packages. Reports as SARIF and JSON. |
| `spring` | The starter rule, the roles `controller`, `service` and `repository`, and a rule that stops controllers from using repositories directly. |
| `reference` | Every setting with comments: six generic roles, ten rules, all four report formats and all data files. Use it to read about the options, then trim it. |

| Option | Default | Meaning |
| --- | --- | --- |
| `--project <dir>` | `.` | Project directory. |
| `--preset <name>` | `starter` | `starter`, `spring` or `reference`. |
| `--path <path>` | `shamash/configs/asm.yml` | Where to write the file, resolved against the project directory. A file elsewhere must be passed to the other commands with `--config`. |
| `--force` | off | Replace an existing policy file. Without it, `init` stops with exit code `2`. |
| `--stdout` | off | Print the policy instead of writing it. |

## validate

```bash
shamash validate
shamash validate --config policies/architecture.yml
```

```text
OK: /work/orders/shamash/configs/asm.yml
```

A policy with mistakes lists each one with its location and exits with code `2`:

```text
Config issues: 2
- ERROR rules[0]: Unknown rule 'graph.noCycle' (no RuleSpec registered)
- ERROR rules[0]: Rule 'graph.noCycle' is configured but not implemented in the engine
```

`scan` and `baseline create` run the same validation before they read any class.

Options: `--project <dir>`, `--config <path>`, `--registry <id>`.

## baseline create

```bash
shamash baseline create
```

```text
Analyzed 4 classes.

Existing architecture debt:
  2 errors
  0 warnings
  0 info

Baseline created:
  /work/orders/.shamash/baseline/asm-baseline.json

Config baseline mode: VERIFY
Future scans will report findings that do not match this baseline.
Commit the config and baseline together.
```

Set `baseline.path` in the policy first, for example `.shamash/baseline/asm-baseline.json`. The starter policy already supplies it. The command scans the project, records every current finding in the baseline file and makes sure the policy has `baseline.mode: VERIFY`. From then on `scan` reports only findings that are not in the file. Commit the policy file and the baseline file together.

| Option | Default | Meaning |
| --- | --- | --- |
| `--project <dir>` | `.` | Project directory. |
| `--config <path>` | see above | Policy file. |
| `--force` | off | Replace an existing baseline with the current findings. Without it, the command stops with exit code `2` when the file exists. |
| `--registry <id>` | `default` | Rule set to use. |

`--force` accepts everything the scan reports at that moment, including violations added since the last baseline. Run `shamash scan` first and read what you are about to accept.

The baseline file and its matching rules are described in the [policy file reference](configuration.md#baseline).

## baseline prune

After fixing violations, compile the same modules again. Prune the baseline, then check what still fails.

```sh
shamash baseline prune
shamash scan
```

Pruning keeps only entries that still match the current findings. When a finding over a limit has improved, pruning lowers its accepted number to the current one. It never accepts a new finding. If a fixed violation returns, the next scan reports it again. Review and commit the smaller baseline.

Use the same policy, registry and compiled modules as the original check. You can pass `--project`, `--config` and `--registry`. Pruning requires an existing baseline in `VERIFY` mode and a complete analysis. It refuses `--force`. Run `scan` to enforce the threshold.

## analysis

Prints a summary of the dependency graph and the hotspots from the data files of an earlier scan.

```bash
shamash analysis --dir .shamash/out/asm
```

```text
Graphs       : nodes=3 edges=3 scc=2 cyclicScc=1
Top cycles   :
  1) orders.domain -> orders.storage -> orders.domain
Hotspots     : classes
  1) orders.domain.Order [FAN_IN=3(#1), METHOD_COUNT=1(#4)]
  2) orders.api.OrderController [FAN_OUT=2(#1), METHOD_COUNT=2(#1), PACKAGE_SPREAD=1(#2)]
  3) orders.domain.OrderPolicy [FAN_IN=1(#2), FAN_OUT=2(#2), METHOD_COUNT=2(#2), PACKAGE_SPREAD=2(#1)]
  4) orders.storage.JdbcOrders [FAN_IN=1(#3), FAN_OUT=1(#3), METHOD_COUNT=2(#3), PACKAGE_SPREAD=1(#3)]
Hotspots     : packages
  1) orders.domain [FAN_IN=2(#1), FAN_OUT=1(#2), METHOD_COUNT=3(#1), PACKAGE_SPREAD=2(#1)]
  2) orders.api [FAN_OUT=1(#1), METHOD_COUNT=2(#2), PACKAGE_SPREAD=1(#2)]
  3) orders.storage [FAN_IN=1(#2), FAN_OUT=1(#3), METHOD_COUNT=2(#3), PACKAGE_SPREAD=1(#3)]
```

`scc` is the number of strongly connected groups in the graph and `cyclicScc` the number of those that contain a cycle. Each hotspot lists its value for a metric and, after `#`, its rank for that metric.

The command reads `analysis-graphs.json`, `analysis-hotspots.json` and `analysis-scores.json`. A scan writes them when the policy [exports the analysis data](configuration.md#export). To see the same summary without exporting anything, run `shamash scan --print-analysis-summary`.

| Option | Default | Meaning |
| --- | --- | --- |
| `--dir <dir>` | `.shamash` | Directory that holds the data files. Use the `Reports:` directory that `scan` prints. |
| `--top <n>` | `5` | Entries per section. |

## facts

Facts are what Shamash read from the bytecode: classes, methods, fields and the dependencies between classes. `facts` queries an exported facts file.

```bash
shamash scan --export-facts
shamash facts --path .shamash/out/asm/facts.jsonl.gz --top 3
```

```text
Project     : orders
Tool        : Shamash 1.0.0
Classes     : 4
Methods     : 7
Fields      : 3
Edges       : 22

--- Top packages by classes ---
1. orders.domain = 2
2. orders.api = 1
3. orders.storage = 1

--- Top packages by edges-from ---
1. orders.domain = 11
2. orders.api = 7
3. orders.storage = 4

--- Top fan-out ---
1. orders.domain.OrderPolicy = 8
2. orders.api.OrderController = 7
3. orders.storage.JdbcOrders = 4

--- Top fan-in ---
1. java.lang.Object = 8
2. orders.domain.Order = 4
3. orders.domain.OrderPolicy = 4
```

To find out why one class depends on another, list the dependencies of a class. Each line is one dependency and what creates it:

```bash
shamash facts --path .shamash/out/asm/facts.jsonl.gz --edge-from orders.api.OrderController
```

```text
orders.api.OrderController -> java.lang.Object [EXTENDS:extends]
orders.api.OrderController -> java.lang.Object [METHOD_CALL:call:INVOKESPECIAL:<init>()V]
orders.api.OrderController -> orders.domain.Order [METHOD_PARAM_TYPE:param:submit]
orders.api.OrderController -> orders.domain.OrderPolicy [FIELD_TYPE:field:policy]
orders.api.OrderController -> orders.domain.OrderPolicy [METHOD_CALL:call:INVOKESPECIAL:<init>()V]
orders.api.OrderController -> orders.domain.OrderPolicy [METHOD_CALL:call:INVOKEVIRTUAL:accepts(Lorders/domain/Order;)Z]
orders.api.OrderController -> orders.domain.OrderPolicy [TYPE_INSTRUCTION:type:NEW]
```

| Option | Default | Meaning |
| --- | --- | --- |
| `--path <file>` | required | `facts.jsonl.gz` or `facts.json`. |
| `--class <name>` | | Print the dependencies to and from one class, and its summary. |
| `--package <prefix>` | | Print the dependencies that start or end in packages with this prefix. |
| `--edge-from <name>` | | Print the dependencies that start at this class. |
| `--edge-to <name>` | | Print the dependencies that end at this class. |
| `--top <n>` | `20` | Rows in each "Top" list. |
| `--max-keys <n>` | `200000` | Upper limit of distinct names counted for the "Top" lists. |

## registry list

```bash
shamash registry list
```

```text
ID       NAME                              IMPLEMENTATION
default  Built-in rules                    io.shamash.asm.core.engine.rules.spi.DefaultAsmRuleRegistryProvider
```

A registry is a set of rules. `default` holds the [18 built-in rules](rules.md). The [registry guide](../REGISTRY_GUIDE.md) shows how to add your own.

## GitHub Actions

The action installs the CLI, runs `shamash scan` and writes the result to the job summary. Build the project in an earlier step.

```yaml
name: Architecture

on:
  pull_request:
  push:
    branches: [main]

jobs:
  shamash:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v5
        with:
          distribution: temurin
          java-version: "17"
      - run: ./gradlew classes
      - uses: aalsanie/shamash@v1.0.0
        with:
          config: shamash/configs/asm.yml
```

Commit the policy and any baseline you use. The step fails on a missing policy, incomplete analysis or findings at the failure threshold. To try Shamash before creating a policy, omit `config` and set `allow-discovery: true`. An explicit path must always exist.

| Input | Default | Meaning |
| --- | --- | --- |
| `project` | `.` | Project directory that holds the compiled classes. |
| `config` | discovered | Policy file relative to `project`. The default lookup accepts either `asm.yml` or `asm.yaml` in `shamash/configs`. |
| `allow-discovery` | `false` | Permit report-only discovery when no policy is found. A discovered policy still runs. |
| `fail-on` | `ERROR` | Same as `--fail-on`. |
| `all-findings` | `false` | `true` prints every finding instead of the first 20. |
| `verbose` | `false` | `true` prints diagnostics. |
| `version` | `1.0.0` | Shamash release to run. A release before 1.0.0 needs `config` or `allow-discovery: true`. |
| `java-version` | `17` | Java version used to run Shamash. |

The output `exit-code` holds the exit code of the scan.

To upload the reports, add a step after the scan. The directory is the `export.outputDir` of your policy:

```yaml
      - uses: actions/upload-artifact@v7
        if: always()
        with:
          name: shamash-reports
          path: .shamash/out/asm
```
