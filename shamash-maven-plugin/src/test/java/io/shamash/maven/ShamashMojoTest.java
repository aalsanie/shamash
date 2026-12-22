// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.maven;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public class ShamashMojoTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();

    @Test public void usesTheConfiguredPolicyAndPreservesItOnRetry() throws Exception {
        var mojo = mojo("scan", "jar");
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("mvn shamash:init"));
        set(mojo, "command", "init");
        mojo.execute();
        assertTrue(new File(files.getRoot(), "team policy.yml").isFile());
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
        set(mojo, "command", "scan");
        set(mojo, "registry", "unknown-provider");
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
    }

    @Test public void defaultPolicySelectionUsesTheCliAndRequiresAPolicy() throws Exception {
        var mojo = mojo("scan", "jar");
        set(mojo, "configFile", null);
        var output = files.newFolder("target", "classes");
        var src = files.newFile("Orders.java");
        java.nio.file.Files.writeString(src.toPath(), "class Orders {}");
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", output.getPath(), src.getPath()));
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
        set(mojo, "command", "init");
        mojo.execute();
        var shortPath = files.getRoot().toPath().resolve("shamash/configs/asm.yml");
        var longPath = shortPath.resolveSibling("asm.yaml");
        java.nio.file.Files.move(shortPath, longPath);
        assertThrows(MojoFailureException.class, mojo::execute);
        assertFalse(java.nio.file.Files.exists(shortPath));
        set(mojo, "command", "scan");
        mojo.execute();
        java.nio.file.Files.copy(longPath, shortPath);
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
    }

    @Test public void blankAndOmittedRegistriesUseTheDefaultAndKeepFailuresVisible() throws Exception {
        var mojo = mojo("init", "jar");
        mojo.execute();
        set(mojo, "command", "scan");
        for (String registry : new String[]{null, "  "}) {
            set(mojo, "registry", registry);
            assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
        }
    }

    @Test public void pomAggregatorsSkipTheScanAndCanInitializeAPolicy() throws Exception {
        var mojo = mojo("scan", "pom");
        mojo.execute();
        assertFalse(new File(files.getRoot(), "team policy.yml").exists());
        set(mojo, "command", "init");
        mojo.execute();
        assertTrue(new File(files.getRoot(), "team policy.yml").exists());
    }

    @Test public void baselineAcceptsCurrentFindingsOnceAndSkipsPomAggregators() throws Exception {
        mojo("baseline", "pom").execute();
        var mojo = mojo("baseline", "jar");
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("mvn shamash:init"));
        set(mojo, "command", "init");
        mojo.execute();
        File source = files.newFile("App.java");
        java.nio.file.Files.writeString(source.toPath(), "public class App {}");
        File classes = files.newFolder("target", "classes");
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.getPath(), source.getPath()));

        set(mojo, "command", "baseline");
        mojo.execute();
        File baseline = new File(files.getRoot(), ".shamash/baseline/asm-baseline.json");
        assertTrue(baseline.isFile());
        long accepted = baseline.lastModified();
        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
        assertEquals(accepted, baseline.lastModified());
    }

    @Test public void baselineReplacesTheExistingFileOnlyWhenAsked() throws Exception {
        var mojo = mojo("init", "jar");
        mojo.execute();
        File source = files.newFile("App.java");
        java.nio.file.Files.writeString(source.toPath(), "public class App {}");
        File classes = files.newFolder("target", "classes");
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.getPath(), source.getPath()));
        set(mojo, "command", "baseline");
        mojo.execute();
        java.nio.file.Path baseline = new File(files.getRoot(), ".shamash/baseline/asm-baseline.json").toPath();
        String current = java.nio.file.Files.readString(baseline);
        String outdated = "{\"version\":1,\"fingerprints\":[\"" + "a".repeat(64) + "\"]}";
        java.nio.file.Files.writeString(baseline, outdated);

        assertTrue(assertThrows(MojoFailureException.class, mojo::execute).getMessage().contains("code 2"));
        assertEquals(outdated, java.nio.file.Files.readString(baseline));
        set(mojo, "replaceBaseline", true);
        mojo.execute();
        assertEquals(current, java.nio.file.Files.readString(baseline));
    }

    @Test public void reportsStartupFailureAndPreservesInterrupts() throws Exception {
        var mojo = mojo("init", "jar");
        set(mojo, "projectDirectory", new File(files.getRoot(), "missing directory"));
        assertTrue(assertThrows(MojoExecutionException.class, mojo::execute).getMessage().contains("Could not start"));
        set(mojo, "projectDirectory", files.getRoot());
        try {
            Thread.currentThread().interrupt();
            assertTrue(assertThrows(MojoExecutionException.class, mojo::execute).getMessage().contains("interrupted"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    private ShamashMojo mojo(String command, String packaging) throws ReflectiveOperationException {
        var mojo = new ShamashMojo();
        set(mojo, "command", command);
        set(mojo, "packaging", packaging);
        set(mojo, "projectDirectory", files.getRoot());
        set(mojo, "configFile", new File(files.getRoot(), "team policy.yml"));
        set(mojo, "failOn", "ERROR");
        List<Artifact> artifacts = new ArrayList<>();
        artifacts.add(artifact(null));
        artifacts.add(artifact(files.getRoot()));
        for (String path : System.getProperty("shamash.test.runtime").split(Pattern.quote(File.pathSeparator))) {
            artifacts.add(artifact(new File(path)));
        }
        set(mojo, "pluginArtifacts", artifacts);
        return mojo;
    }

    private static Artifact artifact(File file) {
        return (Artifact) Proxy.newProxyInstance(Artifact.class.getClassLoader(), new Class<?>[]{Artifact.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getFile")) return file;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void set(ShamashMojo mojo, String name, Object value) throws ReflectiveOperationException {
        Field field = ShamashMojo.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(mojo, value);
    }
}
