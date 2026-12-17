// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.gradle;

import java.util.ArrayList;
import java.util.List;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.tasks.JavaExec;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.Test;

import static org.junit.Assert.*;

public class ShamashPluginTest {
    @Test public void attachesToJavaAndUsesTheMatchingRuntime() {
        Project project = ProjectBuilder.builder().build();
        project.getPluginManager().apply(ShamashPlugin.class);
        project.getPluginManager().apply("java");
        JavaExec scan = (JavaExec) project.getTasks().getByName("shamashCheck");
        Task check = project.getTasks().getByName("check");

        assertTrue(check.getTaskDependencies().getDependencies(check).contains(scan));
        assertTrue(scan.getDependsOn().stream().anyMatch(item ->
                item instanceof org.gradle.api.tasks.TaskProvider && ((org.gradle.api.tasks.TaskProvider<?>) item).getName().equals("classes")));
        assertEquals("io.shamash.cli.MainKt", scan.getMainClass().get());
        assertEquals(project.getProjectDir(), scan.getWorkingDir());
        assertEquals(Integer.toString(Runtime.version().feature()), scan.getJavaLauncher().get().getMetadata().getLanguageVersion().toString());
        var runtime = project.getConfigurations().getByName("shamashRuntime");
        assertTrue(runtime.getExtendsFrom().contains(project.getConfigurations().getByName("shamashRules")));
        var cli = runtime.getDependencies().iterator().next();
        assertEquals("io.github.aalsanie", cli.getGroup());
        assertEquals("shamash-cli", cli.getName());
        assertEquals(System.getProperty("shamash.expectedVersion"), cli.getVersion());
    }

    @Test public void readsOverriddenSettingsWhenTheTaskRuns() throws Exception {
        Project project = ProjectBuilder.builder().build();
        project.getPluginManager().apply("java");
        project.getPluginManager().apply(ShamashPlugin.class);
        JavaExec init = (JavaExec) project.getTasks().getByName("shamashInit");
        JavaExec scan = (JavaExec) project.getTasks().getByName("shamashCheck");
        var defaultFile = project.file("shamash/configs/asm.yml");
        String defaultPolicy = defaultFile.getAbsolutePath();
        assertTrue(assertThrows(org.gradle.api.GradleException.class, () -> arguments(scan)).getMessage().contains("shamashInit"));
        java.nio.file.Files.createDirectories(defaultFile.toPath().getParent());
        java.nio.file.Files.createFile(defaultFile.toPath());
        assertEquals(List.of("scan", "--config", defaultPolicy, "--fail-on", "ERROR"), arguments(scan));
        assertEquals(List.of("init", "--path", defaultPolicy), arguments(init));

        var settings = project.getExtensions().getByType(ShamashExtension.class);
        var file = project.file("policies/team rules.yml");
        java.nio.file.Files.createDirectories(file.toPath().getParent());
        java.nio.file.Files.createFile(file.toPath());
        settings.getConfigFile().set(file);
        settings.getFailOn().set("WARNING");
        settings.getRegistry().set("team");
        assertEquals(List.of("scan", "--config", file.getAbsolutePath(), "--fail-on", "WARNING", "--registry", "team"), arguments(scan));
        assertEquals(List.of("init", "--path", file.getAbsolutePath()), arguments(init));
    }

    private static List<String> arguments(JavaExec task) {
        List<String> values = new ArrayList<>();
        task.getArgumentProviders().get(0).asArguments().forEach(values::add);
        return values;
    }
}
