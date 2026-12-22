// SPDX-License-Identifier: AGPL-3.0-only
package example.shamash;

import java.util.List;
import java.util.Map;
import io.shamash.artifacts.contract.Finding;
import io.shamash.asm.core.config.ValidationError;
import io.shamash.asm.core.config.ValidationSeverity;
import io.shamash.asm.core.config.schema.v1.model.RuleDef;
import io.shamash.asm.core.config.schema.v1.model.RuleKey;
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1;
import io.shamash.asm.core.config.validation.v1.RuleSpec;
import io.shamash.asm.core.engine.rules.DefaultRuleRegistry;
import io.shamash.asm.core.engine.rules.Rule;
import io.shamash.asm.core.engine.rules.RuleRegistry;
import io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider;
import io.shamash.asm.core.facts.model.ClassFact;
import io.shamash.asm.core.facts.query.FactIndex;

/** Adds one team convention alongside the built-in architecture rules. */
public final class TeamRegistry implements AsmRuleRegistryProvider {
    @Override public String getId() { return "team"; }
    @Override public String getDisplayName() { return "Team architecture conventions"; }

    @Override public RuleRegistry create() {
        NoEntryPoints rule = new NoEntryPoints();
        return DefaultRuleRegistry.create(List.of(rule), List.of(rule));
    }

    /** Disallow main methods in the role supplied in params.role. */
    private static final class NoEntryPoints implements Rule, RuleSpec {
        @Override public String getId() { return "team.noEntryPoints"; }
        @Override public RuleKey getKey() { return new RuleKey("team", "noEntryPoints", null); }

        @Override public List<ValidationError> validate(String path, RuleDef rule, ShamashAsmConfigV1 config) {
            Object role = rule.getParams().get("role");
            if (!(role instanceof String) || !config.getRoles().containsKey(role)) {
                return List.of(new ValidationError(path + ".params.role", "Choose a role defined in roles.", ValidationSeverity.ERROR));
            }
            if (rule.getScope() != null || rule.getRoles() != null || rule.getParams().size() != 1) {
                return List.of(new ValidationError(path, "This rule selects classes through params.role only.", ValidationSeverity.ERROR));
            }
            return List.of();
        }

        private static String location(ClassFact type) {
            var location = type.getLocation();
            String entry = location.getEntryPath();
            return entry == null ? location.getOriginPath() : location.getOriginPath() + "!" + entry;
        }

        @Override public List<Finding> evaluate(FactIndex facts, RuleDef rule, ShamashAsmConfigV1 config) {
            String role = (String) rule.getParams().get("role");
            return facts.getClasses().stream()
                    .filter(ClassFact::getHasMainMethod)
                    .filter(type -> role.equals(facts.getClassToRole().get(type.getFqName())))
                    .sorted(java.util.Comparator.comparing(ClassFact::getFqName))
                    .map(type -> new Finding(getId(), "Move the application entry point out of the " + role + " role.",
                            location(type), rule.getSeverity(), type.getFqName(), "main",
                            Map.of("role", role), null, null))
                    .toList();
        }
    }
}
