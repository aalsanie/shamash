// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.gradle;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Scanner;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.attributes.Category;
import org.gradle.api.attributes.Usage;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaToolchainService;

/** Runs the version-matched CLI in a separate JVM, with optional team rule providers. */
public final class ShamashPlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        project.getPluginManager().apply("jvm-toolchains");
        ShamashExtension settings = project.getExtensions().create("shamash", ShamashExtension.class);
        settings.getConfigFile().convention(project.getLayout().getProjectDirectory().file("shamash/configs/asm.yml"));
        settings.getFailOn().convention("ERROR");

        Configuration rules = project.getConfigurations().create("shamashRules", c -> {
            c.setCanBeConsumed(false);
            c.setCanBeResolved(false);
            c.setDescription("Additional Shamash rule provider dependencies");
        });
        Configuration runtime = project.getConfigurations().create("shamashRuntime", c -> {
            c.setCanBeConsumed(false);
            c.setVisible(false);
            c.extendsFrom(rules);
            c.attributes(a -> {
                a.attribute(Usage.USAGE_ATTRIBUTE, project.getObjects().named(Usage.class, Usage.JAVA_RUNTIME));
                a.attribute(Category.CATEGORY_ATTRIBUTE, project.getObjects().named(Category.class, Category.LIBRARY));
            });
        });
        DependencyHandler dependencies = project.getDependencies();
        dependencies.add(runtime.getName(), "io.github.aalsanie:shamash-cli:" + cliVersion());

        register(project, runtime, JavaExec.class, "shamashInit", arguments(project, settings, "init"),
                "Create a starter architecture policy.");
        TaskProvider<JavaExec> check = register(project, runtime, JavaExec.class, "shamashCheck", arguments(project, settings, "scan"),
                "Check compiled production code against the Shamash policy.");
        ShamashArguments baselineArguments = arguments(project, settings, "baseline");
        TaskProvider<ShamashBaselineTask> baseline = register(project, runtime, ShamashBaselineTask.class, "shamashBaseline",
                baselineArguments, "Accept the current findings as the baseline, so that shamashCheck reports only new ones.");
        baseline.configure(task -> {
            task.getReplace().convention(false);
            baselineArguments.getReplace().set(task.getReplace());
        });
        project.getPluginManager().withPlugin("java", ignored -> {
            check.configure(task -> task.dependsOn(project.getTasks().named("classes")));
            baseline.configure(task -> task.dependsOn(project.getTasks().named("classes")));
            project.getTasks().named("check").configure(task -> task.dependsOn(check));
        });
    }

    private static ShamashArguments arguments(Project project, ShamashExtension settings, String command) {
        ShamashArguments args = project.getObjects().newInstance(ShamashArguments.class);
        args.getCommand().set(command);
        args.getConfigFile().set(settings.getConfigFile());
        args.getFailOn().set(settings.getFailOn());
        args.getRegistry().set(settings.getRegistry());
        args.getReplace().convention(false);
        return args;
    }

    private static <T extends JavaExec> TaskProvider<T> register(Project project, Configuration runtime, Class<T> type,
            String taskName, ShamashArguments args, String description) {
        var tools = project.getExtensions().getByType(JavaToolchainService.class);
        var launcher = tools.launcherFor(spec -> spec.getLanguageVersion().set(JavaLanguageVersion.current()));
        return project.getTasks().register(taskName, type, task -> {
            task.setGroup("verification");
            task.setDescription(description);
            task.setWorkingDir(project.getProjectDir());
            task.getJavaLauncher().set(launcher);
            task.setClasspath(runtime);
            task.getMainClass().set("io.shamash.cli.MainKt");
            task.getArgumentProviders().add(args);
        });
    }

    private static String cliVersion() {
        var resource = Objects.requireNonNull(ShamashPlugin.class.getResourceAsStream("version.txt"),
                "Missing Shamash CLI version in the Gradle plugin");
        try (Scanner version = new Scanner(resource, StandardCharsets.UTF_8)) {
            return version.nextLine().trim();
        }
    }
}
