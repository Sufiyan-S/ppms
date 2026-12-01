package com.ppms.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class CorsOriginsConfigTest {

    @Configuration
    static class NoBeans {
    }

    @Test
    void prodProfileAllowsNoLocalhostOriginByDefault() {
        assertThat(allowedOriginsWithProfile("prod")).isEmpty();
    }

    @Test
    void localRunsWithoutAProfileAllowTheViteDevServer() {
        assertThat(allowedOriginsWithProfile()).contains("http://localhost:5173");
    }

    private static String allowedOriginsWithProfile(String... profiles) {
        SpringApplication application = new SpringApplication(NoBeans.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setAdditionalProfiles(profiles);
        try (ConfigurableApplicationContext context = application.run()) {
            return context.getEnvironment().getProperty("cors.allowed-origins");
        }
    }
}
