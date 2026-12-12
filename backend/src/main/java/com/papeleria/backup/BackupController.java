package com.papeleria.backup;

import com.papeleria.contract.api.BackupsApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.audit.AuditService;
import com.papeleria.common.RequestContext;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BackupController implements BackupsApi {
  private final jakarta.servlet.http.HttpServletResponse res;
  private final BackupService backups;
  private final AuditService audit;

  public BackupController(BackupService backups, AuditService audit, HttpServletResponse res) {
    this.res = res;
    this.backups = backups;
    this.audit = audit;
  }

  public record BackupStatus(boolean configured, String lastBackupAt, String lastError, String warning) {}
  public record BackupResult(String file) {}

  @Override
  public ResponseEntity<BackupStatus> getBackupStatus() {
    var status = backups.status();
    return ResponseEntity.ok(new BackupStatus((Boolean) status.get("configured"),
        (String) status.get("lastBackupAt"), (String) status.get("lastError"), (String) status.get("warning")));
  }

  /** «Descargar copia ahora»: genera la copia y la envía al navegador (se borra del servidor después). */
  @Override
  public ResponseEntity<org.springframework.core.io.Resource> downloadBackup() throws IOException {
    Path dir = Files.createTempDirectory("papeleria-copy");
    Path file = backups.createCopy(dir);
    audit.record("BACKUP_DOWNLOADED", "backup", file.getFileName(), null, null, RequestContext.actor());
    try {
      res.setContentType("application/sql");
      res.setHeader("Content-Disposition", "attachment; filename=\"" + file.getFileName() + "\"");
      res.setContentLengthLong(Files.size(file));
      Files.copy(file, res.getOutputStream());
    } finally {
      Files.deleteIfExists(file);
      Files.deleteIfExists(dir);
    }
    // El cuerpo ya se ha escrito en la respuesta servlet.
    return null;
  }

  /** Ejecuta ahora la copia a la carpeta configurada. */
  @Override
  public ResponseEntity<BackupResult> runBackup() {
    var f = backups.runConfigured(RequestContext.actor());
    return ResponseEntity.ok(new BackupResult(f.toString()));
  }
}
