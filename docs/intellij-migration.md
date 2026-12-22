# Using the V1 IntelliJ plugin

The plugin supports IntelliJ IDEA 2024.2.1 through 2026.3. Open an imported Java or Kotlin JVM project and open **Tools → Shamash**. Select **Analyze project**. In **Findings**, select a cycle, choose a reference and click **Open source**. **Explore** shows incoming and outgoing package dependencies. If results are incomplete, open **Details** to see which sources were included and what to do next.

## Upgrading an existing project

The V1 window reads the current source, including edits in the editor. To check an existing YAML policy, compile the project and run `shamash scan` from its root, or use the build plugin. Your existing configs, baselines and reports stay in place. [Build plugins](./build-plugins.md) · [Custom rules and registries](../REGISTRY_GUIDE.md).

| Previous shortcut | What it opens in V1 |
| --- | --- |
| Source Dashboard or Build Dashboard | **Findings** |
| Run Source Scan or Run Build Scan | **Findings** and a new source analysis |

Use the toolbar’s **Cancel** button to stop an analysis. You can remove obsolete configuration and export shortcuts in **Settings → Keymap**.
