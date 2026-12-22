# Write rules for compiled JVM code

To keep your domain independent of storage, save the [domain boundary policy](./domain-boundary.yml) in the root of a compiled Gradle or Maven project and run `shamash scan --config domain-boundary.yml`. It assigns classes to roles by package and reports dependencies from `domain` to `storage`.

For a different constraint, pick from the [18 built-in rules](../rules.md): role dependencies, allowed packages, cycles, coupling, public APIs and the origin of classes and JARs. Each rule links to a complete policy in [examples](./schema/v1/examples/). The [policy file reference](../configuration.md) explains every key.

To see findings on code that deliberately breaks the rules, run the [sample project](./pit-violation/README.md).

## Use the JVM API

Add the dependency `io.github.aalsanie:shamash-asm-core:1.0.0` to your Java or Kotlin application. This Java example reads the policy and compiled classes from the current directory. Run it from the root of the project you want to check.

```java
import io.shamash.asm.core.scan.ScanOptions;
import io.shamash.asm.core.scan.ShamashAsmScanRunner;
import java.nio.file.Path;

class CheckArchitecture {
    public static void main(String[] args) {
        var project = Path.of(".").toAbsolutePath().normalize();
        var result = new ShamashAsmScanRunner().run(new ScanOptions(project));
        if (!result.isSuccess()) {
            throw new IllegalStateException("Architecture check incomplete: " + result);
        }
        for (var finding : result.getEngine().getFindings()) {
            System.out.println(finding.getRuleId() + " " + finding.getMessage());
        }
    }
}
```

The runner looks for `shamash/configs/asm.yml` or `asm.yaml`. With neither file, it runs in discovery mode. With both, it reports an ambiguous policy. Pass an explicit `configPath` to `ScanOptions` if your application requires a particular policy. A completed check can contain violations. Use each finding’s severity to decide whether to fail the build.
