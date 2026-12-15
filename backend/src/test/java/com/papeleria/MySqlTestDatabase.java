package com.papeleria;

import java.sql.DriverManager;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

final class MySqlTestDatabase {
  private MySqlTestDatabase() {}

  static void configure(DynamicPropertyRegistry registry) {
    String server = System.getenv().getOrDefault("TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:3306/");
    String password = System.getenv("MYSQL_ROOT_PASSWORD");
    String schema = "papeleria_test_" + UUID.randomUUID().toString().replace("-", "");
    try (var connection = DriverManager.getConnection(server, "root", password);
         var statement = connection.createStatement()) {
      statement.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
    } catch (java.sql.SQLException e) {
      throw new IllegalStateException("No se pudo crear la base MySQL de pruebas", e);
    }
    registry.add("spring.datasource.url", () -> server + schema + "?connectionTimeZone=UTC&rewriteBatchedStatements=true");
    registry.add("spring.datasource.username", () -> "root");
    registry.add("spring.datasource.password", () -> password);
  }
}
