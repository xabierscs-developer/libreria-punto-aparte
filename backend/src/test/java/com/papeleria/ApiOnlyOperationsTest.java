package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics
@org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiOnlyOperationsTest {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    MySqlTestDatabase.configure(r);
  }

  @Autowired TestRestTemplate http;
  @Autowired Environment env;

  @Test
  void probesAndMetricsWorkWithoutFrontend() {
    assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode().is2xxSuccessful()).isTrue();
    var live = http.getForEntity("/actuator/health/liveness", String.class);
    var ready = http.getForEntity("/actuator/health/readiness", String.class);
    assertThat(live.getStatusCode().is2xxSuccessful()).isTrue();
    assertThat(ready.getStatusCode().is2xxSuccessful()).isTrue();
    // sin detalles de componentes
    assertThat(ready.getBody()).doesNotContain("db").doesNotContain("components").doesNotContain("details");
    var prom = http.getForEntity("/actuator/prometheus", String.class);
    assertThat(prom.getStatusCode().is2xxSuccessful()).isTrue();
    assertThat(prom.getBody()).contains("jvm_memory_used_bytes");
    // otros endpoints de actuator no se exponen
    assertThat(http.getForEntity("/actuator/env", String.class).getStatusCode().value()).isEqualTo(404);
    // no hay frontend embebido
    assertThat(http.getForEntity("/", String.class).getStatusCode().value()).isIn(403, 404);
  }

  @Test
  void shutdownIsGraceful() {
    assertThat(env.getProperty("server.shutdown")).isEqualTo("graceful");
    assertThat(env.getProperty("server.forward-headers-strategy")).isEqualTo("native");
  }

  @Test
  void passwordFileIsReadByPostProcessor() throws Exception {
    var file = Files.createTempFile("dbpass", ".txt");
    Files.writeString(file, "secreto\n");
    var env = new org.springframework.mock.env.MockEnvironment().withProperty("DB_PASSWORD_FILE", file.toString());
    new com.papeleria.config.SecretFilesPostProcessor().postProcessEnvironment(env, null);
    assertThat(env.getProperty("DB_PASSWORD")).isEqualTo("secreto");
    Files.delete(file);
  }
}