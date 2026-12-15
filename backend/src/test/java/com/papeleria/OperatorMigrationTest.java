package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.HashMap;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class OperatorMigrationTest {
  @Test
  void upgradePreservesExistingAuthorsAndRemovesOldSettings() {
    var properties = new HashMap<String, Object>();
    MySqlTestDatabase.configure((key, supplier) -> properties.put(key, supplier.get()));
    var datasource = new DriverManagerDataSource(
        (String) properties.get("spring.datasource.url"),
        (String) properties.get("spring.datasource.username"),
        (String) properties.get("spring.datasource.password"));
    Flyway.configure().dataSource(datasource).locations("classpath:db/mysql").target("1").load().migrate();
    var jdbc = new JdbcTemplate(datasource);
    jdbc.update("INSERT INTO customer(code,name,search_text) VALUES ('LEGACY','Cliente anterior','cliente anterior')");
    Long id = jdbc.queryForObject("SELECT id FROM customer WHERE code='LEGACY'", Long.class);
    jdbc.update("""
        INSERT INTO ledger_entry(customer_id,type,amount_cents,balance_after_cents,idempotency_key,actor_login,actor_name)
        VALUES (?,'TOPUP',1000,1000,?,'local@servidor','Autor anterior')
        """, id, java.util.UUID.randomUUID().toString());
    jdbc.update("UPDATE customer_balance SET balance_cents=1000 WHERE customer_id=?", id);
    jdbc.update("""
        INSERT INTO audit_log(action,entity,entity_id,actor_login,actor_name)
        VALUES ('CUSTOMER_CREATED','customer',?,'local@servidor','Autor anterior')
        """, String.valueOf(id));

    Flyway.configure().dataSource(datasource).locations("classpath:db/mysql").load().migrate();
    assertThat(jdbc.queryForObject("SELECT actor_name FROM ledger_entry WHERE customer_id=?", String.class, id))
        .isEqualTo("Autor anterior");
    assertThat(jdbc.queryForObject("SELECT actor_name FROM audit_log WHERE entity_id=?", String.class, String.valueOf(id)))
        .isEqualTo("Autor anterior");
    assertThat(jdbc.queryForObject("SELECT balance_cents FROM customer_balance WHERE customer_id=?", Long.class, id))
        .isEqualTo(1000);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_setting WHERE `key` LIKE 'pin_%'", Integer.class)).isZero();
  }
}
