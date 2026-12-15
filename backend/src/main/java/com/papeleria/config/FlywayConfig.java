package com.papeleria.config;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FlywayConfig {
  @Bean
  public FlywayMigrationStrategy migrate() { return flyway -> flyway.migrate(); }
}
