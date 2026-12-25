# Rules reference

The rules are yours. Nothing is enforced until your [policy file](configuration.md#rules) lists it, with the [roles](configuration.md#roles), limits, patterns and severity you give it. Shamash ships 18 rules as building blocks, and you can [add your own](../REGISTRY_GUIDE.md) in Java or Kotlin.

Without a policy file, `shamash scan` reports four of them with default limits. Those findings never fail the check. See [discovery scan](cli.md#discovery-scan).

Switch a rule on with an entry under `rules`:

```yaml
rules:
  - type: graph
    name: noCycles
    enabled: true
    severity: ERROR
```

`type` and `name` together are the rule id, here `graph.noCycles`. Every rule also accepts `roles` and `scope` to narrow the classes it looks at.

| Rule | A finding means |
| --- | --- |
| **Layers** | |
| [`arch.forbiddenRoleDependencies`](#archforbiddenroledependencies) | A role uses a role it must not use. |
| [`arch.allowedRoleDependencies`](#archallowedroledependencies) | A role uses a role that is not on its allow list. |
| [`arch.forbiddenPackages`](#archforbiddenpackages) | A class is in a package that must not exist. |
| [`arch.allowedPackages`](#archallowedpackages) | A class is outside the packages you allow. |
| **Dependency graph** | |
| [`graph.noCycles`](#graphnocycles) | Packages depend on each other in a circle. |
| [`graph.maxCycles`](#graphmaxcycles) | There are more groups of circular dependencies than allowed. |
| [`graph.maxDependencyDensity`](#graphmaxdependencydensity) | Too large a share of all possible dependencies exists. |
| [`graph.maxEdgeCount`](#graphmaxedgecount) | There are more dependencies than allowed. |
| **Size and coupling** | |
| [`metrics.maxMethodsPerClass`](#metricsmaxmethodsperclass) | A class has too many methods. |
| [`metrics.maxFieldsPerClass`](#metricsmaxfieldsperclass) | A class has too many fields. |
| [`metrics.maxFanOut`](#metricsmaxfanout) | A package depends on too many packages. |
| [`metrics.maxFanIn`](#metricsmaxfanin) | Too many packages depend on one package. |
| [`metrics.maxPackageSpread`](#metricsmaxpackagespread) | The classes of a package reach into too many packages. |
| **Public API** | |
| [`api.maxPublicTypes`](#apimaxpublictypes) | There are more public classes than allowed. |
| [`api.forbiddenInternalNamePatterns`](#apiforbiddeninternalnamepatterns) | A public class has a name that must stay internal. |
| [`api.forbiddenAnnotationUsage`](#apiforbiddenannotationusage) | A class, method or field carries a forbidden annotation. |
| **Where classes come from** | |
| [`origin.forbiddenJarDependencies`](#originforbiddenjardependencies) | Classes of one JAR use classes of another. |
| [`origin.allowOnlyRoot`](#originallowonlyroot) | A class was read from outside the allowed directories. |

Good to know before you start:

- **Regular expressions are searched, not matched in full.** `legacy` matches `orders.legacy` and `orders.legacyapi`. Anchor an expression with `^` and `$` to match the whole text, and write it in single quotes.
- **Rules about roles need roles.** Define them under [`roles`](configuration.md#roles) first. Classes without a role are ignored by those rules.
- **Some rules report once for the whole project**, with a count instead of names. Their finding is attached to the first class in alphabetical order. `shamash scan --print-analysis-summary` lists the classes and packages with the highest fan-in, fan-out, package spread and method counts.
- A parameter that a rule does not know is an error, and `shamash validate` names it.

The messages on this page are real output. The complete policy next to each rule is a file you can copy.

## Layers

### arch.forbiddenRoleDependencies

Stops one role from using another.

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    enabled: true
    severity: ERROR
    params:
      direction: direct
      forbidden:
        domain: [storage, api]
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `forbidden` | yes | For each role, the roles it must not depend on. |
| `direction` | no | `direct` (default) reports a class of the first role that uses a class of the second. `transitive` also reports the dependencies between roles that lead from the first role to the second through other roles. |

One finding per dependency between two classes, shown at the class that depends on the other:

```text
ERROR   arch.forbiddenRoleDependencies
        Forbidden role dependency observed: 'domain' -> 'storage'. orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
```

With `direction: transitive` and `forbidden: { api: [storage] }`, each dependency between two roles on a path from `api` to `storage` is a finding as well, shown at the first class by name that creates it:

```text
ERROR   arch.forbiddenRoleDependencies
        Forbidden transitive role dependency observed: 'api' -> 'storage'. 'api' depends on 'domain' on the path api -> domain -> storage.
        build/classes/java/main/orders/api/OrderController.class :: orders.api.OrderController

ERROR   arch.forbiddenRoleDependencies
        Forbidden transitive role dependency observed: 'api' -> 'storage'. 'domain' depends on 'storage' on the path api -> domain -> storage.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
```

For a transitive check, `roles` and `scope.includeRoles` select where the path starts. With `roles: [api]`, Shamash still follows `api -> domain -> storage`. Excluding `domain` with `scope.excludeRoles` removes that step from the graph. Package and file filters also restrict which classes can form a path.

Complete policy: [01_arch_forbidden_role_dependencies.yml](asm/schema/v1/examples/01_arch_forbidden_role_dependencies.yml)

### arch.allowedRoleDependencies

The opposite approach: list what is allowed, and everything else between roles is a finding.

```yaml
  - type: arch
    name: allowedRoleDependencies
    enabled: true
    severity: ERROR
    params:
      allow:
        - "api->domain"
        - "storage->domain"
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `allow` | yes | Allowed dependencies, each written `from->to`. A role with no entry may not depend on any other role. Dependencies inside a role are always allowed. |

One finding per dependency between two classes whose roles are not on the list, shown at the class that depends on the other:

```text
ERROR   arch.allowedRoleDependencies
        Disallowed role dependency observed: 'domain' -> 'storage' (not in allow list). orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
```

This rule and `arch.forbiddenRoleDependencies` cannot both cover the same role. To use both, give each entry its own `roles`, for example `roles: [api]` on one and `roles: [domain]` on the other.

Complete policy: [02_arch_allowed_role_dependecies.yml](asm/schema/v1/examples/02_arch_allowed_role_dependecies.yml)

### arch.forbiddenPackages

Fails when a class lives in a package you have retired or never want.

```yaml
  - type: arch
    name: forbiddenPackages
    enabled: true
    severity: ERROR
    params:
      forbidPackages:
        - '^orders\.legacy(\..*)?$'
        - '\.internal\.generated(\..*)?$'
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `forbidPackages` | yes | Regular expressions searched in the package name of each class. |

One finding per class:

```text
ERROR   arch.forbiddenPackages.forbidden
        Package 'com.acme.forbidden' is forbidden for class 'com.acme.forbidden.BadPlace' (matched: ^com\.acme\.forbidden(\..*)?$).
        build/libs/pit-violation.jar!/com/acme/forbidden/BadPlace.class :: com.acme.forbidden.BadPlace
```

Complete policy: [03_arch_forbidden_packages.yml](asm/schema/v1/examples/03_arch_forbidden_packages.yml)

### arch.allowedPackages

Fails when a class lives outside the packages you allow.

```yaml
  - type: arch
    name: allowedPackages
    enabled: true
    severity: ERROR
    params:
      allowPackages:
        - '^orders(\..*)?$'
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `allowPackages` | yes | Regular expressions searched in the package name of each class. A class whose package matches none of them is a finding. |

One finding per class:

```text
ERROR   arch.allowedPackages.api
        Package 'com.acme.api' is not allowed for class 'com.acme.api.PublicApi1'.
        build/libs/pit-violation.jar!/com/acme/api/PublicApi1.class :: com.acme.api.PublicApi1
```

This rule and `arch.forbiddenPackages` cannot both cover the same role; give each entry its own `roles` to use both.

Complete policy: [04_arch_allowed_packages.yml](asm/schema/v1/examples/04_arch_allowed_packages.yml)

## Dependency graph

The four graph rules look at the dependency graph that [`analysis.graphs`](configuration.md#analysis) defines. With the default `granularity: PACKAGE`, a node is a package.

`graph.maxCycles`, `graph.maxDependencyDensity` and `graph.maxEdgeCount` describe the whole graph. Each reports one finding, shown at the first class by name because a report needs a file. That class is not at fault.

### graph.noCycles

Fails when packages depend on each other in a circle.

```yaml
  - type: graph
    name: noCycles
    enabled: true
    severity: ERROR
```

No parameters. Each dependency in a cycle is a separate finding at the first class by name that creates it. Reports show a shortest cycle starting with that dependency when Shamash can trace one. The CLI and the GitHub summary group related findings so you can follow the dependencies in one place.

```text
Shamash reported 2 findings

ERROR   graph.noCycles
        1 dependency cycle (2 findings)
        orders.domain -> orders.storage -> orders.domain
        orders.domain -> orders.storage  build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        orders.storage -> orders.domain  build/classes/java/main/orders/storage/JdbcOrders.class :: orders.storage.JdbcOrders
        Trace the return path. Look for a dependency you can remove or invert.
```

Removing either dependency breaks this cycle. A cycle of more than 12 packages shows the first 12 and ends with the package it started from and its length: `-> ... -> orders.domain (14 nodes)`. In a cyclic group of several thousand nodes the cycles are not traced, and the message shows the dependency only: `orders.domain -> orders.storage -> ... -> orders.domain`.

To see every class that causes a dependency, export the facts and run [`shamash facts`](cli.md#facts).

Complete policy: [05_graph_no_cycle.yml](asm/schema/v1/examples/05_graph_no_cycle.yml)

### graph.maxCycles

Limits the number of cyclic groups: sets of packages that all reach each other. Use it to stop the count from growing while you remove existing cycles.

```yaml
  - type: graph
    name: maxCycles
    enabled: true
    severity: WARNING
    params:
      maxCycles: 3
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `maxCycles` | yes | Largest number of cyclic groups allowed. A whole number, `0` or more. |

One finding for the project:

```text
ERROR   graph.maxCycles
        Cyclic group count (1) exceeds max (0) at granularity 'package'.
        build/libs/pit-violation.jar!/com/acme/a/A.class :: com.acme.a.A
```

Complete policy: [18_graph_max_cycles.yml](asm/schema/v1/examples/18_graph_max_cycles.yml)

### graph.maxDependencyDensity

Limits how tightly the packages are connected. Density is the number of dependencies divided by the number that could exist: `dependencies / (nodes × (nodes - 1))`. Three packages with three dependencies between them have a density of 50%.

```yaml
  - type: graph
    name: maxDependencyDensity
    enabled: true
    severity: WARNING
    params:
      maxDensity: 0.2
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `maxDensity` | yes | Largest density allowed, from `0.0` to `1.0`. |

One finding for the project:

```text
WARNING graph.maxDependencyDensity
        Dependency density (50.0%) exceeds max (20.0%) at granularity 'package'.
        build/classes/java/main/orders/api/OrderController.class :: orders.api.OrderController
```

Complete policy: [06_graph_max_dependency_density.yml](asm/schema/v1/examples/06_graph_max_dependency_density.yml)

### graph.maxEdgeCount

Limits the total number of dependencies between packages.

```yaml
  - type: graph
    name: maxEdgeCount
    enabled: true
    severity: WARNING
    params:
      maxEdges: 500
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `maxEdges` | yes | Largest number of dependencies allowed. A whole number, `0` or more. Several uses of one package by another count once. |

One finding for the project:

```text
ERROR   graph.maxEdgeCount
        Edge count (2) exceeds max (1) at granularity 'package'.
        build/libs/pit-violation.jar!/com/acme/a/A.class :: com.acme.a.A
```

Complete policy: [07_graph_max_edge_count.yml](asm/schema/v1/examples/07_graph_max_edge_count.yml)

## Size and coupling

### metrics.maxMethodsPerClass

```yaml
  - type: metrics
    name: maxMethodsPerClass
    enabled: true
    severity: WARNING
    params:
      maxMethods: 60
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `maxMethods` | yes | Largest number of methods allowed in one class. Every method in the class file counts, including constructors and methods the compiler adds. |

One finding per class:

```text
ERROR   metrics.maxMethodsPerClass
        Method count (7) exceeds max (0) for class 'com.acme.core.CoreService'.
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
```

Complete policy: [08_metrics_max_methods_per_class.yml](asm/schema/v1/examples/08_metrics_max_methods_per_class.yml)

### metrics.maxFieldsPerClass

```yaml
  - type: metrics
    name: maxFieldsPerClass
    enabled: true
    severity: WARNING
    params:
      maxFields: 30
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `maxFields` | yes | Largest number of fields allowed in one class. Every field in the class file counts. |

One finding per class:

```text
ERROR   metrics.maxFieldsPerClass
        Field count (4) exceeds max (0) for class 'com.acme.core.CoreService'.
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
```

Complete policy: [09_metrics_max_fields_per_class.yml](asm/schema/v1/examples/09_metrics_max_fields_per_class.yml)

### metrics.maxFanOut

Fails when a package depends on more than `max` other packages.

```yaml
  - type: metrics
    name: maxFanOut
    enabled: true
    severity: WARNING
    params:
      max: 35
      includeExternal: false
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `max` | yes | Largest number of packages one package may depend on. |
| `includeExternal` | no | `true` also counts packages that were not scanned, such as `java.util`. Default `false`. |

The rule checks packages independently of `analysis.graphs.granularity`. Each package over the limit gets one finding at its first class by name. The CLI lists up to five dependencies to help you investigate.

```text
ERROR   metrics.maxFanOut
        Fan-out (1) exceeds max (0) for package 'com.acme.core'.
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
        Dependencies include com.acme.infra.
        Review which dependencies belong together and which responsibilities could move.
```

Complete policy: [10_metrics_max_fan_out.yml](asm/schema/v1/examples/10_metrics_max_fan_out.yml)

### metrics.maxFanIn

Fails when more than `max` packages depend on one package.

```yaml
  - type: metrics
    name: maxFanIn
    enabled: true
    severity: WARNING
    params:
      max: 40
      includeExternal: false
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `max` | yes | Largest number of packages that may depend on one package. |
| `includeExternal` | no | `true` also checks the packages that were not scanned. Default `false`. |

It works per package, like `metrics.maxFanOut`. One finding per package that too many others depend on:

```text
ERROR   metrics.maxFanIn
        Fan-in (1) exceeds max (0) for package 'com.acme.infra'.
        build/libs/pit-violation.jar!/com/acme/infra/InfraRepo.class :: com.acme.infra.InfraRepo
```

Complete policy: [11_metrics_max_fan_in.yml](asm/schema/v1/examples/11_metrics_max_fan_in.yml)

### metrics.maxPackageSpread

Fails when the classes of a package depend on more than `max` other packages.

```yaml
  - type: metrics
    name: maxPackageSpread
    enabled: true
    severity: WARNING
    params:
      max: 15
      includeExternal: false
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `max` | yes | Largest number of other packages the classes of one package may use. |
| `includeExternal` | no | `true` also counts packages that were not scanned. Default `false`. |

Without `roles` and `scope` it counts the same thing as `metrics.maxFanOut`. With them the two differ: this rule counts every scanned package a class reaches, while `metrics.maxFanOut` counts only the packages that pass the same filter.

One finding per package over the limit:

```text
ERROR   metrics.maxPackageSpread
        Package spread (2) exceeds max (0) for package 'com.acme.core'.
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
```

Complete policy: [12_metrics_max_package_spread.yml](asm/schema/v1/examples/12_metrics_max_package_spread.yml)

## Public API

These rules are most useful with `roles`, so that they look only at the packages you publish.

### api.maxPublicTypes

Limits the number of public classes.

```yaml
  - type: api
    name: maxPublicTypes
    roles: [api]
    enabled: true
    severity: WARNING
    params:
      max: 50
      includeNested: false
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `max` | yes | Largest number of public classes allowed. |
| `includeNested` | no | Count nested classes. Default `true`. |
| `includeInterfaces` | no | Count interfaces. Default `true`. |
| `includeEnums` | no | Count enums. Default `true`. |
| `includeAnnotations` | no | Count annotation types. Default `true`. |

One finding for the project, or one per role when `roles` is set:

```text
ERROR   api.maxPublicTypes
        Public API types count (4) exceeds max (1).
        build/libs/pit-violation.jar!/com/acme/api/GeneratedProxy.class :: com.acme.api.GeneratedProxy
```

Complete policy: [13_api_max_public_type.yml](asm/schema/v1/examples/13_api_max_public_type.yml)

### api.forbiddenInternalNamePatterns

Fails when a public class has a name that should not be visible, such as generated or implementation classes.

```yaml
  - type: api
    name: forbiddenInternalNamePatterns
    roles: [api]
    enabled: true
    severity: ERROR
    params:
      forbid:
        - '\$Companion$'
        - '/internal/'
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `forbid` | yes | Regular expressions searched in the name of each public class. The name is written with slashes and `$` for nested classes: `com/acme/api/Outer$Inner`. |

One finding per class:

```text
ERROR   api.forbiddenInternalNamePatterns
        Forbidden internal name pattern matched public API type: 'com/acme/api/GeneratedProxy' (matched: .*GeneratedProxy.*)
        build/libs/pit-violation.jar!/com/acme/api/GeneratedProxy.class :: com.acme.api.GeneratedProxy
```

Complete policy: [14_api_forbidden_internal_name_pattern.yml](asm/schema/v1/examples/14_api_forbidden_internal_name_pattern.yml)

### api.forbiddenAnnotationUsage

Fails when a class, method or field carries an annotation you forbid, for example to keep framework annotations out of the domain.

```yaml
  - type: api
    name: forbiddenAnnotationUsage
    roles: [domain]
    enabled: true
    severity: ERROR
    params:
      forbid:
        - '^jakarta\.persistence\.'
        - '^org\.springframework\.'
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `forbid` | yes | Regular expressions searched in the annotation name, in the forms `com.acme.Foo`, `com/acme/Foo` and `Lcom/acme/Foo;`. |

Only annotations that are kept in the class file are seen. Annotations with source retention, such as Lombok's, are not. One finding per use:

```text
ERROR   api.forbiddenAnnotationUsage
        Forbidden annotation 'com.acme.annotations.InternalApi' used on class 'com.acme.core.CoreService' (matched: ^com\.acme\.annotations\.InternalApi$)
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
```

Complete policy: [15_api_forbbiden_annotation_usage.yml](asm/schema/v1/examples/15_api_forbbiden_annotation_usage.yml)

## Where classes come from

### origin.forbiddenJarDependencies

Fails when classes read from one JAR use classes read from another. Use it for boundaries between modules that are checked as JAR files.

```yaml
  - type: origin
    name: forbiddenJarDependencies
    enabled: true
    severity: ERROR
    params:
      forbid:
        - from: 'orders-api-.*\.jar$'
          to: 'orders-storage-.*\.jar$'
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `forbid` | yes | Pairs of regular expressions. `from` and `to` are searched in the path and in the file name of the JAR a class was read from. |

Both JARs must be part of the scan, so list them under [`jarGlobs`](configuration.md#which-classes-are-read). One finding per dependency between two classes, shown at the class that depends on the other:

```text
ERROR   origin.forbiddenJarDependencies
        Forbidden origin dependency detected: 'pit-violation.jar' -> 'pit-violation.jar' (matched forbid.from='.*build/libs/.*\.jar$', forbid.to='.*build/libs/.*\.jar$'). com.acme.core.CoreService depends on com.acme.infra.InfraRepo.
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
```

Complete policy: [16_origin_forbidden_jar_dependecies.yml](asm/schema/v1/examples/16_origin_forbidden_jar_dependecies.yml)

### origin.allowOnlyRoot

Fails when a class was read from a place you did not expect, for example a stray JAR picked up by a broad pattern.

```yaml
  - type: origin
    name: allowOnlyRoot
    enabled: true
    severity: ERROR
    params:
      roots:
        - "build/classes"
        - "target/classes"
```

| Parameter | Required | Meaning |
| --- | --- | --- |
| `roots` | yes | Directories that classes may come from. A relative path starts at the project directory. |

One finding per class:

```text
ERROR   origin.allowOnlyRoot
        Class 'com.acme.core.CoreService' has bytecode origin outside allowed roots: build/libs/pit-violation.jar
        build/libs/pit-violation.jar!/com/acme/core/CoreService.class :: com.acme.core.CoreService
```

Complete policy: [17_origin_allowed_only_root.yml](asm/schema/v1/examples/17_origin_allowed_only_root.yml)

## Your own rules

Rules beyond these 18 are added through a registry. See the [registry guide](../REGISTRY_GUIDE.md).
