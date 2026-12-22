package com.iretail.experimentation.admin.autoconfig;

import com.iretail.experimentation.admin.service.AuditTrail;
import com.iretail.experimentation.admin.service.ExperimentAdminService;
import com.iretail.experimentation.admin.service.InMemoryAuditTrail;
import com.iretail.experimentation.admin.web.ExperimentAdminController;
import com.iretail.experimentation.core.config.InMemoryExperimentRepository;
import com.iretail.experimentation.core.spi.Clock;
import com.iretail.experimentation.core.spi.ExperimentRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@AutoConfiguration
@ConditionalOnProperty(prefix = "iretail.experimentation.admin", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(ExperimentationAdminProperties.class)
public class ExperimentationAdminAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ExperimentRepository experimentRepository() {
        return new InMemoryExperimentRepository();
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock experimentClock() {
        return java.time.Instant::now;
    }

    @Bean
    @ConditionalOnMissingBean
    public AuditTrail experimentAuditTrail() {
        return new InMemoryAuditTrail();
    }

    @Bean
    @ConditionalOnMissingBean
    public ExperimentAdminService experimentAdminService(ExperimentRepository repository, Clock clock, AuditTrail audit) {
        return new ExperimentAdminService(repository, clock, audit);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.web.bind.annotation.RestController")
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class WebConfiguration {

        @Bean
        @ConditionalOnMissingBean
        ExperimentAdminController experimentAdminController(ExperimentAdminService service) {
            return new ExperimentAdminController(service);
        }
    }
}
