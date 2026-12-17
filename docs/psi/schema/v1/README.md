# Source policy reference

Use a version 1 `psi.yml` when integrating the Shamash PSI library. Start with the [Spring example](./examples/01_quickstart_spring.yml) or the [complete policy](./examples/10_full_showcase.yml).

## Select sources and roles

Set `project.sourceGlobs.include` and `exclude` to the files you want to check. Under `roles`, give each role an ID, a priority from 0 to 100 and a match expression. A higher priority wins when roles overlap.

```yaml
roles:
  controller:
    priority: 100
    match:
      anyOf:
        - classNameEndsWith: Controller
        - annotation: org.springframework.web.bind.annotation.RestController
```

A match expression uses a single condition or combines expressions with `anyOf`, `allOf` or `not`. Match by package, class name, annotation, interface, superclass or the presence of a main method. [Examples of every matcher](./examples/02_matchers_all_leaves.yml).

## Choose rules

Each item in `rules` names a `type` and `name`, its `severity`, whether it is `enabled`, its target `roles` and its rule-specific `params`. Use `scope` to include or exclude roles, packages or file globs for one rule. [Scope example](./examples/03_scope_filters.yml).

| Rule | What to configure |
| --- | --- |
| `arch.forbiddenRoleDependencies` | Set the reference `kinds` and the disallowed source and target roles in `forbidden`. [Dependency example](./examples/01_quickstart_spring.yml) |
| `naming.bannedSuffixes` | List prohibited suffixes in `banned`. Optionally limit the roles and choose case sensitivity. [Naming example](./examples/04_naming_banned_suffixes.yml) |
| `metrics.maxMethodsByRole` | Set method count limits by role. You can select method kinds and exclude names by regex. [Method limits](./examples/05_metrics_max_methods.yml) |
| `deadcode.unusedPrivateMembers` | Select fields, methods or classes to check and specify ignored annotations, roles or names. [Unused member example](./examples/06_deadcode_unused_private_members.yml) |
| `packages.rolePlacement` | Set the expected package pattern for each role. [Package placement](./examples/07_packages_role_placement.yml) |
| `packages.rootPackage` | Use `EXPLICIT` for a named package. `AUTO` uses the project’s configured root package. [Root package example](./examples/08_packages_root_package_explicit.yml) |

## Exceptions and validation

An exception names its `id` and `reason`, the declarations it should `match` and the rule IDs to `suppress`. You can add an `expiresOn` date in `YYYY-MM-DD` format. Match by file glob, package, class, method, field, annotation or role. [Exception with all match fields](./examples/09_exceptions_all_match_fields.yml).

Set `project.validation.unknownRule` to `ERROR` to reject an unknown rule ID, `WARN` to report it, or `IGNORE` to skip it. The schema lists the accepted keys and types. [Version 1 schema](../../../../shamash-psi-core/src/main/resources/shamash/psi/schema/v1/shamash-psi.schema.json).
