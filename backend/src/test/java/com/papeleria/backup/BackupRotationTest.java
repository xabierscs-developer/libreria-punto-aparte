package com.papeleria.backup;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BackupRotationTest {
  @TempDir Path dir;

  private void copy(LocalDate d) throws IOException {
    Files.writeString(dir.resolve("papeleria-" + d.toString().replace("-", "") + "-220000-1.sql"), "x");
  }

  private Set<String> names() throws IOException {
    try (var s = Files.list(dir)) {
      return s.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
    }
  }

  @Test
  void keeps7Daily4Weekly12MonthlyAndIgnoresOtherFiles() throws IOException {
    LocalDate end = LocalDate.of(2026, 12, 12);
    for (int i = 0; i < 800; i++) copy(end.minusDays(i));
    Files.writeString(dir.resolve("notas.txt"), "no tocar");

    new BackupService(null, null, null).rotate(dir);

    var kept = names();
    assertThat(kept).contains("notas.txt");
    // las 7 diarias mas recientes
    for (int i = 0; i < 7; i++) {
      assertThat(kept).contains("papeleria-" + end.minusDays(i).toString().replace("-", "") + "-220000-1.sql");
    }
    // un dia fuera de las diarias, semanal y mensual no es la ultima de su periodo: se borra
    assertThat(kept).doesNotContain("papeleria-" + end.minusDays(400).toString().replace("-", "") + "-220000-1.sql");
    // como maximo 7 + 4 + 12 copias (+ el fichero ajeno)
    assertThat(kept.size() - 1).isBetween(12, 23);
    // la copia mas antigua conservada pertenece a los ultimos 12 meses
    List<String> sql = kept.stream().filter(n -> n.endsWith(".sql")).sorted().toList();
    assertThat(sql.get(0).substring(10, 18).compareTo("20251201")).isGreaterThanOrEqualTo(0);
  }

  @Test
  void fewCopiesAreAllKept() throws IOException {
    for (int i = 0; i < 5; i++) copy(LocalDate.of(2026, 12, 1).plusDays(i));
    new BackupService(null, null, null).rotate(dir);
    assertThat(names()).hasSize(5);
  }
}