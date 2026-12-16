package com.papeleria.auth;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

@Component
public class AuthBootstrap implements ApplicationRunner {
  private final AuthService auth;
  private final ConfigurableApplicationContext context;
  public AuthBootstrap(AuthService auth,ConfigurableApplicationContext context) { this.auth=auth;this.context=context; }
  @Override public void run(ApplicationArguments args) {
    auth.bootstrap();
    if(context.getEnvironment().getProperty("papeleria.emergency-recovery",Boolean.class,false)) {
      // Explicit operator-only command. Never enabled by the deployment configuration.
      System.out.println("Código de recuperación de admin (un solo uso): " + auth.emergencyCode());
      SpringApplication.exit(context,()->0);
    }
  }
}
