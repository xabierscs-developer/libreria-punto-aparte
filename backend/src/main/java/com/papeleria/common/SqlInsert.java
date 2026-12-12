package com.papeleria.common;

import java.sql.Statement;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

public final class SqlInsert {
  private SqlInsert() {}
  public static long id(JdbcTemplate jdbc, String sql, Object... args) {
    var key = new GeneratedKeyHolder();
    jdbc.update(connection -> {
      var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
      for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
      return statement;
    }, key);
    return java.util.Objects.requireNonNull(key.getKey()).longValue();
  }
}
