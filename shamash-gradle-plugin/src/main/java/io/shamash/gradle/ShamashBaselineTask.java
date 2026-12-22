// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.gradle;

import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.options.Option;
import org.gradle.work.DisableCachingByDefault;

/** Adds the replace option to shamashBaseline. */
@DisableCachingByDefault(because = "Writes the baseline from the current findings")
public abstract class ShamashBaselineTask extends JavaExec {
    @Input
    @Option(option = "replace", description = "Replace the existing baseline with the current findings.")
    public abstract Property<Boolean> getReplace();
}
