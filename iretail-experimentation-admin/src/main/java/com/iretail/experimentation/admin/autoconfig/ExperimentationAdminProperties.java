package com.iretail.experimentation.admin.autoconfig;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Off by default so the B2C production profile does not expose management endpoints. */
@ConfigurationProperties(prefix = "iretail.experimentation.admin")
public record ExperimentationAdminProperties(@DefaultValue("false") boolean enabled) {
}
