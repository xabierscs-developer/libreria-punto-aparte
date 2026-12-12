package com.papeleria.config;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

@Configuration
@EnableConfigurationProperties(DataSourceProperties.class)
public class DataSourceConfig {
  @Bean
  @Primary
  public DataSource writeDataSource(DataSourceProperties properties) {
    return properties.initializeDataSourceBuilder().build();
  }

  @Bean
  @Primary
  public JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }

  @Bean
  public JdbcTemplate readJdbc(DataSource ds) { return new JdbcTemplate(ds); }

  @Bean
  public PlatformTransactionManager transactionManager(DataSource ds) {
    // Preserve the serialized writes used for ledger idempotency and automatic customer codes.
    return new DataSourceTransactionManager(ds) {
      @Override
      protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        try {
          new JdbcTemplate(ds).queryForObject("SELECT id FROM app_write_lock WHERE id=1 FOR UPDATE", Integer.class);
        } catch (RuntimeException e) {
          try {
            org.springframework.jdbc.datasource.DataSourceUtils.getConnection(ds).rollback();
          } catch (java.sql.SQLException rollbackError) {
            e.addSuppressed(rollbackError);
          }
          doCleanupAfterCompletion(transaction);
          throw e;
        }
      }
    };
  }
}
