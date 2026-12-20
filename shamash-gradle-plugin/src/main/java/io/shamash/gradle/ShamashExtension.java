// SPDX-License-Identifier: AGPL-3.0-only
package io.shamash.gradle;

import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;

/** Settings shared by shamashInit, shamashCheck and shamashBaseline. */
public abstract class ShamashExtension {
    public abstract RegularFileProperty getConfigFile();
    public abstract Property<String> getFailOn();
    public abstract Property<String> getRegistry();
}
