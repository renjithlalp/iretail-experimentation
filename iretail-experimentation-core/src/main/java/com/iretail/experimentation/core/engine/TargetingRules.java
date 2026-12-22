package com.iretail.experimentation.core.engine;

import java.util.Map;
import java.util.Objects;

/** Exact-match targeting: every targeting entry must equal the context attribute of the same name. */
public final class TargetingRules {

    private TargetingRules() {
    }

    public static boolean matches(Map<String, String> targeting, Map<String, String> attributes) {
        for (Map.Entry<String, String> rule : targeting.entrySet()) {
            if (!Objects.equals(attributes.get(rule.getKey()), rule.getValue())) {
                return false;
            }
        }
        return true;
    }
}
