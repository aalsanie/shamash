// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.gradle;

import java.util.ArrayList;
import java.util.List;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.process.CommandLineArgumentProvider;

/** Keeps lazy configuration and file names with spaces intact in a forked CLI. */
public abstract class ShamashArguments implements CommandLineArgumentProvider {
    @Input public abstract Property<String> getCommand();
    // Init creates this file. For a missing check policy, the CLI prints the recovery command.
    @Internal public abstract RegularFileProperty getConfigFile();
    @Input public abstract Property<String> getFailOn();
    @Input @Optional public abstract Property<String> getRegistry();
    @Input public abstract Property<Boolean> getReplace();

    @Override public Iterable<String> asArguments() {
        var file = getConfigFile().getAsFile().getOrNull();
        String command = getCommand().get();
        if (command.equals("init")) {
            return file == null ? List.of("init") : List.of("init", "--path", file.getAbsolutePath());
        }
        if (file != null && !file.exists()) {
            throw new GradleException("Missing Shamash policy at " + file.getAbsolutePath()
                    + ". Run the shamashInit Gradle task to create it, or set shamash.configFile to your existing policy.");
        }
        List<String> args = new ArrayList<>(command.equals("baseline") ? List.of("baseline", "create") : List.of("scan"));
        if (file != null) args.addAll(List.of("--config", file.getAbsolutePath()));
        if (command.equals("scan")) {
            if (file == null) args.add("--require-config");
            args.addAll(List.of("--fail-on", getFailOn().get()));
        }
        if (command.equals("baseline") && getReplace().get()) {
            args.add("--force");
        }
        if (getRegistry().isPresent()) {
            args.add("--registry");
            args.add(getRegistry().get());
        }
        return args;
    }
}
