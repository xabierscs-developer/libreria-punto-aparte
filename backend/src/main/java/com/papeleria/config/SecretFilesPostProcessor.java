package com.papeleria.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** Soporta DB_PASSWORD_FILE (secretos de Docker/Compose) sin exponer la contrasena en el entorno. */
public class SecretFilesPostProcessor implements EnvironmentPostProcessor {
  @Override
  public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication app) {
    String file = env.getProperty("DB_PASSWORD_FILE");
    if (file == null || file.isBlank()) return;
    try {
      String secret = Files.readString(Path.of(file), StandardCharsets.UTF_8).strip();
      env.getPropertySources().addFirst(new MapPropertySource("secretFiles", Map.of("DB_PASSWORD", secret)));
    } catch (IOException e) {
      throw new IllegalStateException("No se puede leer DB_PASSWORD_FILE: " + file, e);
    }
  }
}
