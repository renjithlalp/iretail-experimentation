package com.iretail.experimentation.admin.api;

import java.util.List;
import java.util.Map;

public record CreateExperimentRequest(String key, boolean enabled, List<VariantDto> variants, Map<String, String> targeting) {
}
