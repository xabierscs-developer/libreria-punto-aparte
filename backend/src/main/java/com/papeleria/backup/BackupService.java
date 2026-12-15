package com.papeleria.backup;

import com.papeleria.audit.AuditService;
import com.papeleria.common.Actor;
import com.papeleria.settings.SettingsService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class BackupService {
  private static final Logger log = LoggerFactory.getLogger(BackupService.class);
  private static final Actor SYSTEM = new Actor("system", "system");
  private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
  private static final Pattern FILE = Pattern.compile("papeleria-(\\d{8})-(\\d{6})-\\d+\\.sql");

  private final org.springframework.boot.jdbc.autoconfigure.DataSourceProperties database;
  private final SettingsService settings;
  private final AuditService audit;
  private final AtomicReference<String> lastError = new AtomicReference<>();

  public BackupService(SettingsService settings, AuditService audit, org.springframework.boot.jdbc.autoconfigure.DataSourceProperties database) {
    this.database = database;
    this.settings = settings;
    this.audit = audit;
  }

  public boolean configured() {
    return settings.getBool("backup_enabled") && !settings.get("backup_dir").isBlank();
  }

  public Map<String, Object> status() {
    var m = new java.util.LinkedHashMap<String, Object>();
    m.put("configured", configured());
    m.put("lastBackupAt", settings.get("last_backup_at"));
    if (lastError.get() != null) m.put("lastError", lastError.get());
    if (!configured()) m.put("warning", "Sin copia de seguridad configurada");
    return m;
  }

  /** Copia transaccional MySQL mediante mysqldump. La restauración se verifica por separado. */
  public synchronized Path createCopy(Path dir) throws IOException {
    Files.createDirectories(dir);
    Path target = Files.createTempFile(dir, "papeleria-" + NAME.format(LocalDateTime.now()) + "-", ".sql").toAbsolutePath();
    Path errors = Files.createTempFile("papeleria-dump-", ".log");
    try {
      var uri = java.net.URI.create(database.getUrl().substring(5));
      String name = uri.getPath().substring(1);
      var builder = new ProcessBuilder("mysqldump", "--host=" + uri.getHost(),
          "--port=" + (uri.getPort() < 0 ? 3306 : uri.getPort()),
          "--user=" + database.getUsername(), "--single-transaction", "--no-tablespaces",
          "--set-gtid-purged=OFF", "--triggers", name);
      builder.environment().put("MYSQL_PWD", database.getPassword());
      builder.redirectOutput(target.toFile()).redirectError(errors.toFile());
      Process process = builder.start();
      if (!process.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)) {
        process.destroyForcibly();
        process.waitFor();
        throw new IOException("Tiempo agotado al crear la copia MySQL");
      }
      if (process.exitValue() != 0) throw new IOException("mysqldump no pudo crear la copia");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      Files.deleteIfExists(target);
      throw new IOException("Copia interrumpida", e);
    } catch (IOException e) {
      Files.deleteIfExists(target);
      throw e;
    } finally {
      Files.deleteIfExists(errors);
    }
    try {
      verify(target);
    } catch (RuntimeException | IOException e) {
      Files.deleteIfExists(target);
      throw e;
    }
    return target;
  }

  static void verify(Path file) throws IOException {
    if (!Files.isRegularFile(file) || Files.size(file) == 0) {
      throw new IOException("La copia SQL está vacía");
    }
  }

  @Scheduled(cron = "${app.backup-cron:0 0 22 * * *}")
  public void scheduled() {
    if (configured()) runConfigured(SYSTEM);
  }

  public Path runConfigured(Actor actor) {
    try {
      Path dir = Path.of(settings.get("backup_dir"));
      Path f = createCopy(dir);
      rotate(dir);
      settings.set("last_backup_at", java.time.Instant.now().toString());
      lastError.set(null);
      audit.record("BACKUP_CREATED", "backup", f.getFileName(), null, null, actor);
      return f;
    } catch (Exception e) {
      log.error("Backup fallido", e);
      lastError.set(e.getMessage());
      audit.record("BACKUP_FAILED", "backup", null, null, Map.of("error", String.valueOf(e.getMessage())), actor);
      throw new IllegalStateException("Backup fallido: " + e.getMessage(), e);
    }
  }

  /** Conserva 7 diarias, 4 semanales y 12 mensuales (la copia más reciente de cada periodo). */
  void rotate(Path dir) throws IOException {
    List<Path> files;
    try (Stream<Path> s = Files.list(dir)) {
      files = s.filter(p -> FILE.matcher(p.getFileName().toString()).matches())
          .sorted((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString())).toList();
    }
    Set<String> days = new HashSet<>(), weeks = new HashSet<>(), months = new HashSet<>();
    Set<Path> keep = new HashSet<>();
    for (Path p : files) {
      Matcher m = FILE.matcher(p.getFileName().toString());
      m.matches();
      LocalDate d = LocalDate.parse(m.group(1), DateTimeFormatter.BASIC_ISO_DATE);
      String day = d.toString();
      String week = d.get(IsoFields.WEEK_BASED_YEAR) + "-" + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
      String month = d.getYear() + "-" + d.getMonthValue();
      if (days.size() < 7 && days.add(day)) keep.add(p);
      if (weeks.size() < 4 && weeks.add(week)) keep.add(p);
      if (months.size() < 12 && months.add(month)) keep.add(p);
    }
    for (Path p : files) if (!keep.contains(p)) Files.deleteIfExists(p);
  }
}
