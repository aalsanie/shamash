# Try the built-in rules on a sample project

This Java project contains package cycles, misplaced classes and other rule violations. From this directory, build the JAR and check it with the supplied policy.

```sh
sh gradlew jar
shamash scan --config src/main/resources/shamash/configs/asm.yml
```

In PowerShell, build with `.\gradlew.bat jar`. The check reports violations and returns exit code `4`. Run `shamash analysis --dir .shamash/reports/asm` to inspect the exported graphs, hotspots and scores. Select a finding, look up its rule in the [rules reference](../../rules.md), change the corresponding class under `src/main/java`, rebuild the JAR and rerun the same command. [Policy](./src/main/resources/shamash/configs/asm.yml) · [Java sources](./src/main/java/).
