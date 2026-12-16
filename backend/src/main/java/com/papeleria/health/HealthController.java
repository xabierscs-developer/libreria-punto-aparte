package com.papeleria.health;

import com.papeleria.contract.api.HealthApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.backup.BackupService;
import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController implements HealthApi {
  private final com.papeleria.auth.AuthService auth;
  private final jakarta.servlet.http.HttpServletRequest request;
  private final ReconciliationService reconciliation;
  private final BackupService backups;

  public HealthController(ReconciliationService reconciliation, BackupService backups, com.papeleria.auth.AuthService auth, jakarta.servlet.http.HttpServletRequest request) {
    this.reconciliation = reconciliation;
    this.backups = backups;
    this.auth = auth;
    this.request = request;
  }

  public record HealthResponse(String status, Object reconciliation, Map<String, Object> backup) {}

  @Override
  public ResponseEntity<HealthResponse> getHealth() {
    var session = auth.session(com.papeleria.auth.AuthController.token(request, auth.cookieName()));
    if(session.isEmpty() || session.get().user().mustChangePassword()) {
      return ResponseEntity.ok(new HealthResponse("UP", "pending", Map.of("configured", false)));
    }
    var r = reconciliation.last();
    return ResponseEntity.ok(new HealthResponse(r == null || r.ok() ? "UP" : "DEGRADED",
        r == null ? "pending" : r, backups.status()));
  }
}
