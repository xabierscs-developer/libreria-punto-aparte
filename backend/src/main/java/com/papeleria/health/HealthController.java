package com.papeleria.health;

import com.papeleria.contract.api.HealthApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.backup.BackupService;
import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController implements HealthApi {
  private final ReconciliationService reconciliation;
  private final BackupService backups;

  public HealthController(ReconciliationService reconciliation, BackupService backups) {
    this.reconciliation = reconciliation;
    this.backups = backups;
  }

  public record HealthResponse(String status, Object reconciliation, Map<String, Object> backup) {}

  @Override
  public ResponseEntity<HealthResponse> getHealth() {
    var r = reconciliation.last();
    return ResponseEntity.ok(new HealthResponse(r == null || r.ok() ? "UP" : "DEGRADED",
        r == null ? "pending" : r, backups.status()));
  }
}
