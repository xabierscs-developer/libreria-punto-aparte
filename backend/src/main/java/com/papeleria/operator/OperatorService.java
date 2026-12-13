package com.papeleria.operator;

import com.papeleria.audit.AuditService;
import com.papeleria.common.Actor;
import com.papeleria.common.BusinessException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorService {
  public static final String COOKIE = "papeleria_operator";
  public static final String REQUEST_ATTRIBUTE = "operator";
  public record Operator(String id, String name) {
    public Actor actor() { return new Actor("operator:" + id, name); }
  }
  private final JdbcTemplate jdbc;
  private final AuditService audit;
  private final String cookieName;
  public OperatorService(JdbcTemplate jdbc, AuditService audit,
      @org.springframework.beans.factory.annotation.Value("${papeleria.operator-cookie:" + COOKIE + "}") String cookieName) {
    if (!cookieName.matches("[A-Za-z0-9_-]{1,64}")) {
      throw new IllegalStateException("papeleria.operator-cookie debe cumplir [A-Za-z0-9_-]{1,64}");
    }
    this.jdbc = jdbc;
    this.audit = audit;
    this.cookieName = cookieName;
  }
  public String cookieName() { return cookieName; }
  public Optional<Operator> find(String id) {
    if (id == null || !id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) return Optional.empty();
    return jdbc.query("SELECT id, name FROM users WHERE id=?",
        (rs, row) -> new Operator(rs.getString(1), rs.getString(2)), id).stream().findFirst();
  }
  @Transactional
  public Operator identify(String requestedName) {
    if (requestedName == null || requestedName.isBlank() || requestedName.length() > 100
        || requestedName.codePoints().anyMatch(Character::isISOControl)) {
      throw BusinessException.validation("Indica un nombre de operario de 1 a 100 caracteres");
    }
    String name = requestedName.strip().replaceAll("\\s+", " ");
    String normalized = name.toLowerCase(Locale.ROOT);
    var existing = jdbc.query("SELECT id, name FROM users WHERE normalized_name=?",
        (rs, row) -> new Operator(rs.getString(1), rs.getString(2)), normalized);
    if (!existing.isEmpty()) return existing.get(0);
    var operator = new Operator(UUID.randomUUID().toString(), name);
    jdbc.update("INSERT INTO users(id,name,normalized_name) VALUES (?,?,?)", operator.id(), name, normalized);
    audit.record("OPERATOR_REGISTERED", "users", operator.id(), null,
        java.util.Map.of("name", name), operator.actor());
    return operator;
  }
}
