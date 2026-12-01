package com.ppms.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/** Runs @Async methods on Spring Boot's applicationTaskExecutor. */
@Configuration
@EnableAsync
public class AsyncConfig {
}
