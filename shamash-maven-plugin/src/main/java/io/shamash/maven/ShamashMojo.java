// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.maven;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;

/** Implements the goals described in META-INF/maven/plugin.xml. */
public final class ShamashMojo extends AbstractMojo {
    private File projectDirectory;
    private File configFile;
    private String command;
    private String packaging;
    private String failOn;
    private String registry;
    private boolean replaceBaseline;
    private List<Artifact> pluginArtifacts;

    @Override public void execute() throws MojoExecutionException, MojoFailureException {
        if ("pom".equals(packaging) && !"init".equals(command)) {
            getLog().info("Skipping the POM module. Shamash reads the compiled classes of JVM modules.");
            return;
        }
        String classpath = pluginArtifacts.stream().map(Artifact::getFile)
                .filter(f -> f != null && f.isFile()).map(File::getAbsolutePath)
                .collect(Collectors.joining(File.pathSeparator));
        File java = new File(System.getProperty("java.home"), "bin/java");
        List<String> args = new ArrayList<>(List.of(java.getPath(), "-Dshamash.buildTool=maven",
                "-cp", classpath, "io.shamash.cli.MainKt", command));
        if ("init".equals(command)) {
            if (configFile != null) args.addAll(List.of("--path", configFile.getAbsolutePath()));
        } else {
            if (configFile != null && !configFile.exists()) {
                throw new MojoFailureException("Missing Shamash policy at " + configFile
                        + ". Run mvn shamash:init to create it, or set shamash.configFile to your existing policy.");
            }
            if ("baseline".equals(command)) {
                args.add("create");
                if (replaceBaseline) args.add("--force");
            } else {
                if (configFile == null) args.add("--require-config");
                args.addAll(List.of("--fail-on", failOn));
            }
            if (configFile != null) args.addAll(List.of("--config", configFile.getAbsolutePath()));
            if (registry != null && !registry.isBlank()) args.addAll(List.of("--registry", registry));
        }
        Process child;
        try {
            child = new ProcessBuilder(args).directory(projectDirectory).inheritIO().start();
        } catch (IOException ex) {
            throw new MojoExecutionException("Could not start the Shamash CLI using " + java.getPath(), ex);
        }
        try {
            int status = child.waitFor();
            if (status != 0) throw new MojoFailureException("Shamash exited with code " + status + ". See the CLI guidance above.");
        } catch (InterruptedException ex) {
            child.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new MojoExecutionException("Shamash was interrupted", ex);
        }
    }
}
