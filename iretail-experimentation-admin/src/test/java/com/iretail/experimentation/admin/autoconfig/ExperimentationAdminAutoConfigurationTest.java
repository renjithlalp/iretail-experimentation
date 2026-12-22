package com.iretail.experimentation.admin.autoconfig;

import static org.assertj.core.api.Assertions.assertThat;

import com.iretail.experimentation.admin.service.ExperimentAdminService;
import com.iretail.experimentation.admin.web.ExperimentAdminController;
import com.iretail.experimentation.core.spi.ExperimentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ExperimentationAdminAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExperimentationAdminAutoConfiguration.class));

    @Test
    void disabledByDefault() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(ExperimentAdminService.class);
            assertThat(context).doesNotHaveBean(ExperimentRepository.class);
        });
    }

    @Test
    void enabledRegistersServiceAndRepository() {
        runner.withPropertyValues("iretail.experimentation.admin.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(ExperimentAdminService.class);
            assertThat(context).hasSingleBean(ExperimentRepository.class);
            // Not a servlet application, so the controller must not be registered.
            assertThat(context).doesNotHaveBean(ExperimentAdminController.class);
        });
    }

    @Test
    void consumerBeansOverrideDefaults() {
        ExperimentRepository custom = org.mockito.Mockito.mock(ExperimentRepository.class);
        runner.withPropertyValues("iretail.experimentation.admin.enabled=true")
                .withBean(ExperimentRepository.class, () -> custom)
                .run(context -> assertThat(context.getBean(ExperimentRepository.class)).isSameAs(custom));
    }
}
