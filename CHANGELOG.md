# Changelog

## [1.0.0]

### Added

- Run architecture checks in Gradle’s `check` or Maven’s `verify`. Both plugins support team rule registries. [Build setup](docs/build-plugins.md) · [Custom rule example](REGISTRY_GUIDE.md).
- Install the CLI on macOS or Linux with `brew install aalsanie/tap/shamash`. [Installation](QUICK_START.md).
- CLI and GitHub Actions checks explain missing build output, incomplete analysis and policy failures. The Action accepts a project directory and exposes the exit code.
- Explore Java and Kotlin package dependencies in IntelliJ IDEA. Findings link cycles to the source references that form them. [Upgrading the plugin](docs/intellij-migration.md).
- The IntelliJ plugin supports IntelliJ IDEA 2026.3.
- Accept the findings a codebase already has from the build with `./gradlew shamashBaseline` or `./mvnw compile shamash:baseline`. Add `--replace` or `-Dshamash.replaceBaseline=true` to replace an existing baseline. [Accept existing violations](docs/build-plugins.md#accept-existing-violations).
- `shamash scan` and the GitHub job summary show how many findings the baseline accepted. The engine API reports the number in `EngineRunSummary.findingStats`.
- Run the CLI on Windows without installing Java. `shamash-cli-1.0.0-windows-x64.zip` contains its own runtime. [Installation](QUICK_START.md#windows).
- Reference pages for the [built-in rules](docs/rules.md), the [policy file](docs/configuration.md) and the [CLI and GitHub Action](docs/cli.md).
- The Gradle plugin declares support for the configuration cache.
- Use [`shamash baseline prune`](docs/cli.md#baseline-prune) after a cleanup to remove resolved entries without accepting new violations.
- Set [`analysis.graphs.moduleRoot`](docs/configuration.md#analysis) to keep module boundaries stable when packages change.
- The CLI and GitHub summary group related cycle dependencies, give next steps for common findings and show up to five example dependencies for fan-out findings.

### Fixed

- The Bash and PowerShell installers handle the CLI release ZIP.
- Accepting an annotated class, field or method no longer accepts a different class or member with the same signature in the same output.
- Baseline creation verifies the policy change before writing. A missing path, conflicting report path or incomplete analysis leaves the baseline untouched.
- A transitive role rule can select a starting role and still find paths through intermediate roles.
- Default policies include production packages named `generated`.
- The CLI returns exit code `2` for malformed arguments and ambiguous config paths. `shamash init` recognizes an existing `asm.yaml`.
- An option value can match a command name. An extra command after `scan` now produces an error and a recovery hint.
- A mistyped command lists the available commands instead of a parser message.
- Baseline loading rejects malformed JSON, duplicate keys or fingerprints, and invalid SHA-256 fingerprints. A scan that cannot use the baseline gives the reason.
- Unresolved Kotlin member references mark source analysis as partial, including when a local parameter shares the member name.
- `shamash baseline create` switches `baseline.mode` to `VERIFY` when the policy writes the baseline entry on one line.
- A baseline no longer hides a new violation next to an accepted one. A new class or dependency that breaks an accepted layer or JAR boundary fails the check, and so does a new dependency inside an accepted cycle. Removing an accepted violation no longer fails it.
- Changing the allow list of `arch.allowedPackages` or `arch.allowedRoleDependencies` no longer brings accepted findings back.
- `origin.allowOnlyRoot` reports class locations relative to the project, so its baseline entries stay valid on another machine or in another checkout directory.
- The example policies read the compiled classes of standard Gradle and Maven projects, and none of them writes a baseline during a scan.
- The `reference` preset uses `baseline.mode: VERIFY` and no longer rewrites the baseline on every scan.
- An accepted finding about a package or the whole dependency graph no longer returns when an unrelated class is added. This applies to `graph.maxCycles`, `graph.maxDependencyDensity`, `graph.maxEdgeCount`, `metrics.maxFanIn`, `metrics.maxFanOut`, `metrics.maxPackageSpread` and `api.maxPublicTypes`.
- A policy created by `shamash init` no longer skips production classes in a package with a segment named `test`.
- `graph.maxDependencyDensity` prints its limit rounded like the measured density.

### Changed

- The GitHub Action and build plugins require a policy by default. Set `allow-discovery: true` on the Action to allow a report-only run without a policy. The CLI supports `scan --require-config` for automation.
- The CLI, build plugins and JVM runner accept a single `asm.yml` or `asm.yaml`. If both exist, choose a policy explicitly.
- Recompile JVM integrations that instantiate `EngineRunSummary` or use the Kotlin `copy` methods on `EngineRunSummary` or `GraphsConfig`. The new fields change those binary signatures.
- Core libraries and the CLI use AGPL-3.0-only. The IntelliJ plugin source uses Apache-2.0 and its bundled core libraries use AGPL-3.0-only.
- The artifacts API supports reading a baseline by path and encoding it as JSON. `BaselineFingerprint.entry` and `BaselineEntries` compare findings with accepted entries, and `OutdatedBaselineException` reports a baseline of an earlier version.
- Remove `layeringViolations` from `OverallWeights` constructor calls and scoring configurations when upgrading.
- IntelliJ extensions that registered `io.shamash.asmRuleRegistryProvider` must remove that registration. Use a team registry with the CLI or build plugins for custom policy checks.
- `arch.forbiddenRoleDependencies`, `arch.allowedRoleDependencies` and `origin.forbiddenJarDependencies` report one finding per dependency between two classes instead of one per pair of roles or JARs. The message names both classes.
- With `direction: transitive`, `arch.forbiddenRoleDependencies` reports each dependency between roles that leads to the forbidden role, also when a direct dependency exists.
- `graph.noCycles` reports one finding per dependency that is part of a cycle, shown at a class that creates it, instead of up to ten cycles shown at the alphabetically first class.
- `metrics.maxFanIn`, `metrics.maxFanOut` and `metrics.maxPackageSpread` report one finding per package over the limit. Each names the package and is shown at a class of that package, instead of one finding with a count.
- **Upgrading from an earlier version or V1 candidate?** Recompile and run `shamash scan`. A baseline written by an earlier version identifies findings differently, so the scan reports every finding, names the file and stops with exit code `3`. Review the findings, then replace the baseline with `shamash baseline create --force`, `./gradlew shamashBaseline --replace` or `./mvnw compile shamash:baseline -Dshamash.replaceBaseline=true`.
- The baseline file has `"version": 2`. For the `graph.max…`, `metrics.max…` and `api.maxPublicTypes` rules it records the accepted number, so an accepted finding fails the check only when its number grows. `shamash baseline prune` lowers the number after an improvement. [How findings are recognized](docs/configuration.md#baseline).
- Findings of the dependency rules carry the class that is depended on in the data entry `dependency`, and a cycle dependency in `from` and `to`. The entries `examples`, `examplesTruncated`, `allowCount`, `allowPackagesCount`, `path`, `cycle`, `cycleIndex`, `cycleCount` and `cyclesTruncated` are gone from these rules.
- The policies written by `shamash init` and the scan without a policy skip Gradle's test output (`build/classes/*/test`) instead of every folder named `test`. Production packages with a segment named `test` are now checked.
- `analysis.graphs.granularity: MODULE` builds one node per package directly below the package that all scanned classes share, instead of one per first package segment.
- The scan scope `PROJECT_WITH_EXTERNAL_BUCKETS` is deprecated. It reads the same classes as `PROJECT_ONLY`, and validation reports a warning.
- `shamash scan --include-facts` is deprecated and has no effect.

## [0.92.0]

### Added
- Java/Kotlin APIs for discovery and configured bytecode scans, custom rule registries, and in-memory results
- Maven Central publications for `shamash-artifacts`, `shamash-export`, and `shamash-asm-core`
- Publication, signing, consumer compatibility, and API/ABI verification

### Changed
- Aligned the CLI, GitHub Action, IntelliJ plugin, and published libraries on version 0.92.0
- Coordinated Maven Central, GitHub Release, and JetBrains Marketplace publishing from one release tag

## [0.91.1]

### Fixed
- Replaced deprecated ToolWindowFactory overrides by switching Shamash ASM/PSI ToolWindow factories to Java-only implementations
- Removed IntelliJ Platform internal API usage from plugin version reporting
- Declared Kotlin K2 compatibility for supported IDEs

## [0.90.0]
### Added
- Users can set scan knobs in CLI/IntelliJ without editing YAML
- UI shows which overrides were applied
- Roles debug is exportable and visible
- ASM export: writes roles.json when `export.artifacts.roles.enabled: true`
- UI new Roles tab: role search + class search
- CLI and IntelliJ can select a registry provider
- In memory outputs for graphs + hotspots + scoring
- Add analysis sidecar
- Add the Analysis tab (Graphs / Hotspots / Scoring)

### Fixed
- UI actions (Scan / Validate / Export) now show progress and defer execution until indexing finishes
- CLI (scan) now constructs ShamashAsmEngine(toolName, toolVersion) using `package.implementationVersion`
- IntelliJ ASM actions now construct ShamashAsmEngine(toolName, toolVersion) using `PluginManagerCore`
- ASM Run Scan smart mode during indexing by starting the background progress
- Fall back to in-memory analysis when export artifacts are missing
- Validate psi config should redirect user to dashboard upon successful validation

## [0.80.0]
### Update
- Refactored baseline and extracted BaselineFingerprint
- Extend ASM config v1 export with optional `export.artifacts` toggles
- Extend `EngineExportResult` with optional sidecar artifact paths

### Added
- Added a complete IntelliJ Plugin E2E test suite
- Added export-sidecar artifact
- Added Facts export as `facts.jsonl.gz` + `facts.json` for ASM scans.
- Wired Facts export into ASM engine export step and exposed factsPath in export results.
- Extended CLI to support facts
  - new facts subcommand to summarize and filter exported facts
- IntelliJ ASM ToolWindow
  - new Facts tab with lazy loading.
added advanced setting includeFactsInMemory to optionally keep facts in scan result.

### Fixed
- Fix OverrideOnly invocation; migrate panels to UiDataProvider
  - Use ActionManager.tryToExecute instead of calling AnAction.actionPerformed directly
  - Replace DataProvider/getData with UiDataProvider/uiDataSnapshot(DataSink)
  - Ensure PROJECT is exposed via DataContext for action execution

### Removed
- Removed grid layout references
- Removed unused `fromInstant` method

## [0.70.3]
### Update
- Updated IntelliJ Platform target from 2024.2 to 2024.2.1+ 
- Support Kotlin’s supportsKotlinPluginMode descriptor 
- Eliminate unresolved extension point warnings.

## [0.70.2]
### Fixed
- Simplified UI and added clear instructions 
- UI Dashboard panel overlapping action buttons
- UI Config panel overlapping action buttons
- Updated ASM Config tab summary messaging to reflect state accurately
- Adjusted validate config to redirect to dashboard only on successful validation.
- Fixed Open Reference YAML action enforcing UTF-8 on the virtual file

### Removed
- Removed UI redundant labels

## [0.70.1]
### Added
- Added test suite for `shamash-artifacts` module
- Added test suite for `shamash-export` module
- Added test suite for `shamash-asm-core` module
- Added test suite for `shamash-psi-core` module

### Fixed
- Fixed GlobMatcher compilation/normalization to correctly match * / ** patterns across platforms
- Support “match anywhere” behavior for relative globs.

### Changed
- Updated ASM config validation to support engine rule-id provider .
- Updated ASM config validation to validate unknown rules based on unknownRule policy.

## [0.70.0]
### Added

- Major refactor: modularized the codebase into five modules for clearer ownership and reuse:
  - **shamash-artifacts** — shared contracts, models, and finding/report primitives.
  - **shamash-export** — export pipeline (orchestration, report builders, exporters, output layout).
  - **shamash-psi-core** — PSI/source analysis core (config/validation + analysis engine integration).
  - **shamash-asm-core** — ASM/bytecode analysis core (scan → facts → engine → baseline/export).
  - **shamash-intellij-plugin** — IntelliJ UI/actions/tool windows wiring for PSI + ASM.
- ASM ToolWindow with **Dashboard / Findings / Config** tabs wired.
- ASM actions: **Run Scan**, **Validate Config**, **Create Config from Reference**, **Open Reference Config**, **Export Reports**.
- In-memory **ASM UI state service** with listeners + automatic tab navigation.
- Findings UI: table + details panel, selection persistence, state-driven rendering.
- Config UI: config discovery + open/create/validate flows with settings override support.
- Bytecode scan primitives: **BytecodeOrigin** + **BytecodeScanner** (roots resolution, glob filtering, scope bucketing, deterministic ordering, truncation limits, best-effort IO error capture).
- **ShamashAsmScanRunner** orchestration: config load/validate → bytecode scan → fact extraction → engine execution → baseline/export integration.
- Added dependency (`org.snakeyaml:snakeyaml-engine`).
- ASM engine enhancements:
  - `EngineRunSummary.RuleStats` counters for configured/executed/skipped **rule instances**.
  - Finding normalization + stable sorting + de-dupe keys.
  - Engine error stabilization (de-dupe + stable sorting).
  - Engine-owned role classification (priority matching; populates `FactIndex.roles` + `classToRole`).
  - Engine-owned exception suppression (compiled matchers: rule/type/name/role/class/package/path/glob).
  - Engine-owned baseline flow: NONE / GENERATE (atomic write fallback) / VERIFY (suppress by fingerprints).
  - Export pipeline wired via **shamash-export** with overwrite gating and normalized output directory resolution.

### Fixed

- ASM config locator parity with PSI: search `ProjectLayout.ASM_CONFIG_CANDIDATES` across resource roots + fallback to project root, with settings override.
- avoid invalid VFS child names; prevent duplicated `shamash/configs/...` segments.
- IntelliJ write actions: command-based writes return values safely (avoid `Unit?` mismatches).
- Swing naming collision: replaced ambiguous `component()` usage to avoid invoke/property conflicts.
- Rule registry executability check now uses the default registry implementation (removed invalid `RuleRegistry.allIds()` usage).
- `graph.maxDependencyDensity` parsing uses `Params.requireDouble("max", min, max)`.
- UnknownRulePolicy parsing tolerates lowercase values (`ERROR/WARN/IGNORE` and `error/warn/ignore`).
- Rule execution wiring calls `Rule.evaluate(facts, rule, config)` with explicit named arguments.
- Baseline fingerprinting handles blank `filePath` via a stable fallback path input.
- Export overwrite gating: `overwrite=false` skips export when any requested report already exists.

### Removed

- Removed unused rule-context mutation approach (`withRuleDef`) in favor of the direct `Rule.evaluate(...)` contract.


## [0.60.1]
### Fixed
- Existing bug related to role assignment for a specific rule caused any rule with a role not to take effect
  - patched ConfigSemanticValidator to execute rule key regardless of role being there or not
  - the engine expand authored roles into instance of name.type.role at runtime
- Populated classToRole facts with a fallback to UAST extractor
- Added test bed application and documentation

## [0.60.0]
### Fixed
- Stabilize PSI Config v1 contract (reference YAML + JSON schema + binder alignment)
- Tighten param typing + validation messages (maps vs lists, non-empty rules, regex lists, etc.)
- Refactor scan pipeline for IDE safety (smart-mode read actions) + progress indicator file names
- Update engine/baseline/export/fixes/UI wiring to new config pipeline
- Fixed `facts.classToRole` only includes roles for classes found in the current file.

### Added
- Configurable architecture engine
- Configurable code structure engine
- Configurable fixes engine
- Added Exception suppression complete production ready
- Complete Role coverage build class→role mapping across source globs cache it per project
- Glob: scope globs + exception fileGlob
- Complete exception matching (fileGlob + role + annotations + expiry enforcement)
- Complete exporters JSON + SARIF + xml, + html
- Baseline mode & complete Kotlin support
- Complete UI layer
- Make the plugin complete
- Show violations instantly as you type and can point to exact code + quick fixes → that’s valuable.
- Complete refactoring and auto fixing
- Team configurable rules via our json/yaml schema through rule DSL
- Indexing + accurate suppressions + exportable reports.
- CLI runner produces SARIF/JSON/HTML/XML.
- A minimal CI integration (GitHub Actions template) that uploads SARIF to code scanning.
- A PSI dashboard that consumes exported artifacts.
- Baseline complete support
- Export layer
- Scan layer runner

### Removed
- Removed opinionated inspections and fixes and descriptions
- Removed legacy architecture module
- Removed static inspections and fixes

## [0.41.1]
### Removed
- Remove deprecated TreeSearch and use installTreeSpeedSearch for search tab
### Updated
- update gradle to 8.13
- remove deprecated methods/classes

## [0.4.0]
### Fixed
- Support latest IDE
## [0.3.0]
### Added
- Shamash Dashboard
  - Findings and violations
  - Hierarchy tree
  - Search capabilities
  - Reports
- Exportable `xml` and `json` violations and fixes reports
- Exportable `html` os overall architecture score
- ASM / PSI hybrid scans
### Fixed
- Compatibility issues with 24.x.x.x intellij version

## [0.2.0]
### Added
- Actionable quick-fix infrastructure across PSI inspections.
- SafeMoveRefactoring powered by IntelliJ refactoring APIs:
  - Moves classes to the correct package
  - Updates package declarations
  - Fixes imports and references
  - Supports undo/redo
  - Create missing package directories when needed
- Root package auto-detection + resolution workflow
  - RootPackageResolver
  - TargetPackageResolver
  - “Set detected root as project root” flow (project-level alignment)
- Layer-aware root package fix
  - Detects class layer (Controller/Service/DAO/Util/Workflow/CLI)
  - Moves to correct target package when the structure exists
  - Falls back safely when the structure cannot be inferred
- Dead code delete fix
  - Safe deletion using IDE safe-delete mechanics
  - Integrated into DeadCodeInspection for unused methods/classes (conservative default)

### Changed
- Inspections refactored for clarity
- Dead code detection made conservative by design
  - Avoids noisy “unused” reporting in layers where reflection / frameworks often call code indirectly
  - Prevents risky safe-delete suggestions where uncertainty exists
- PackageRootInspection improved
  - Detects classes outside the configured project root
  - Also detects structurally misplaced classes (wrong layer package)
  - Fix now performs the full refactor instead of only recommending a target package

### Fixed
- Multiple quick-fix “no-op” cases where pressing Apply Fix did not change code.
- Incorrect or ambiguous PSI element validity checks (descriptor/parent resolution).
- Package move edge cases where packages did not exist (now created safely).
- Non-triggering package/layer detection scenarios by tightening dependency queries and layer inference rules.

### Known limitations
- Dead code detection remains intentionally conservative; Shamash prefers **not warning** over deleting something indirectly used.
- ASM layer is not included yet; PSI is complete and locked, ASM begins next.


### [0.1.0]

### Added
- Controller to DAO dependency inspection
- Service to Controller dependency inspection
- Layer-based method count enforcement
- One-public-method rule for controllers
- Forbidden private methods in architectural layers (Controller, Service, DAO)
- Utility class structural enforcement
- Naming convention inspection with banned suffixes (`Manager`, `Helper`, `Impl`)
- Abbreviation detection for class names
- Root package enforcement with configurable base package
- Unused class detection
- Unused method detection
- Safe deletion quick fixes with IntelliJ undo support
- Remove unused classes and methods
- Make utility classes `final`
- Make utility methods `static`
- Remove private modifiers from forbidden layers
- Remove Spring stereotype annotations from utility classes
- Rename classes to comply with naming rules
- Configure root package directly from inspection results
