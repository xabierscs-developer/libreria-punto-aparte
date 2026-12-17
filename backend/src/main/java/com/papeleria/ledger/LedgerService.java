package com.papeleria.ledger;

import com.papeleria.audit.AuditService;
import com.papeleria.common.Actor;
import com.papeleria.common.BusinessException;
import com.papeleria.common.Source;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class LedgerService {
  private final JdbcTemplate jdbc;
  private final AuditService audit;

  public LedgerService(JdbcTemplate jdbc, AuditService audit) {
    this.jdbc = jdbc;
    this.audit = audit;
  }

  public record Cmd(UUID key, long customerId, EntryType type, long signedCents,
                    String note, Source source, Long reversesId, String importJobId) {}

  public record Result(LedgerEntry entry, boolean replay) {}

  static final RowMapper<LedgerEntry> MAPPER = (rs, i) -> mapEntry(rs, null);

  static LedgerEntry mapEntry(java.sql.ResultSet rs, String customerName) throws java.sql.SQLException {
    return new LedgerEntry(
        rs.getLong("id"), rs.getLong("customer_id"), EntryType.valueOf(rs.getString("type")),
        rs.getLong("amount_cents"), rs.getLong("balance_after_cents"),
        rs.getObject("reverses_entry_id") == null ? null : rs.getLong("reverses_entry_id"),
        rs.getString("note"), Source.valueOf(rs.getString("source")),
        rs.getString("actor_name"), rs.getString("actor_login"), rs.getString("created_at"),
        rs.getString("idempotency_key"), customerName);
  }

  @Transactional
  public Result apply(Cmd c, Actor actor) {
    var existing = findByKey(c.key());
    if (existing.isPresent()) {
      var e = existing.get();
      if (e.customerId() != c.customerId() || e.amountCents() != c.signedCents() || e.type() != c.type()) {
        throw BusinessException.conflict("IDEMPOTENCY_CONFLICT",
            "La Idempotency-Key ya se usó con una operación distinta");
      }
      return new Result(e, true);
    }
    var active = jdbc.query("SELECT active FROM customer WHERE id = ?",
        (rs, i) -> rs.getInt(1), c.customerId());
    if (active.isEmpty()) throw BusinessException.notFound("Cliente");
    if (active.get(0) == 0) {
      throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CUSTOMER_INACTIVE",
          "El cliente está de baja");
    }

    int updated = jdbc.update("""
        UPDATE customer_balance
           SET balance_cents = balance_cents + ?, version = version + 1,
               last_entry_at = CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z'),
               updated_at    = CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')
         WHERE customer_id = ?
        """,
        c.signedCents(), c.customerId());
    if (updated == 0) {
      throw BusinessException.notFound("Cliente");
    }

    Long newBalance = jdbc.queryForObject("SELECT balance_cents FROM customer_balance WHERE customer_id=?", Long.class, c.customerId());
    Long id = com.papeleria.common.SqlInsert.id(jdbc, """
        INSERT INTO ledger_entry(customer_id,type,amount_cents,balance_after_cents,
                                 idempotency_key,reverses_entry_id,note,source,import_job_id,actor_login,actor_name)
        VALUES (?,?,?,?,?,?,?,?,?,?,?)
        """, c.customerId(), c.type().name(), c.signedCents(), newBalance,
        c.key().toString(), c.reversesId(), c.note(), c.source().name(), c.importJobId(),
        actor.login(), actor.name());

    audit.record("LEDGER_" + c.type(), "ledger_entry", id, null,
        Map.of("customerId", c.customerId(), "amountCents", c.signedCents(), "balanceAfter", newBalance),
        actor);
    return new Result(findById(id), false);
  }

  /**
   * Ruta ligera para importaciones: mismas reglas (cliente activo, ledger append-only) pero sin
   * lectura previa ni auditoría por fila (el job deja un único IMPORT_EXECUTED). La unicidad de la clave
   * de idempotencia la garantiza la BD.
   */
  public void applyBulk(Cmd c, Actor actor) {
    int updated = jdbc.update("""
        UPDATE customer_balance
           SET balance_cents = balance_cents + ?, version = version + 1,
               last_entry_at = CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z'),
               updated_at    = CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')
         WHERE customer_id = ?
           AND EXISTS (SELECT 1 FROM customer WHERE id = ? AND active = 1)
        """,
        c.signedCents(), c.customerId(), c.customerId());
    if (updated == 0) {
      var active = jdbc.query("SELECT active FROM customer WHERE id = ?", (rs, i) -> rs.getInt(1), c.customerId());
      if (active.isEmpty()) throw BusinessException.notFound("Cliente");
      throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CUSTOMER_INACTIVE", "El cliente está de baja");
    }
    Long newBalance = jdbc.queryForObject("SELECT balance_cents FROM customer_balance WHERE customer_id=?", Long.class, c.customerId());
    jdbc.update("""
        INSERT INTO ledger_entry(customer_id,type,amount_cents,balance_after_cents,
                                 idempotency_key,reverses_entry_id,note,source,import_job_id,actor_login,actor_name)
        VALUES (?,?,?,?,?,?,?,?,?,?,?)
        """, c.customerId(), c.type().name(), c.signedCents(), newBalance, c.key().toString(),
        c.reversesId(), c.note(), c.source().name(), c.importJobId(), actor.login(), actor.name());
  }

  public record BulkMove(UUID key, long customerId, EntryType type, long signedCents, String note, String createdAt) {}

  /**
   * Inserción masiva de movimientos (importaciones) dentro de la transacción de escritura ya abierta:
   * saldos calculados en memoria bajo el bloqueo de escritura, INSERT en lote y un UPDATE por cliente.
   * Mismas reglas que apply(): cliente activo, saldo puede quedar negativo.
   */
  public void applyBulkBatch(List<BulkMove> moves, String importJobId, Actor actor) {
    record State(boolean active, long balance) {}
    Map<Long, State> state = new java.util.HashMap<>();
    jdbc.query("""
        SELECT c.id, c.active, b.balance_cents FROM customer c JOIN customer_balance b ON b.customer_id = c.id
        """, rs -> {
      state.put(rs.getLong(1), new State(rs.getInt(2) == 1, rs.getLong(3)));
    });
    Map<Long, Long> running = new java.util.LinkedHashMap<>();
    List<Object[]> inserts = new java.util.ArrayList<>(moves.size());
    for (BulkMove m : moves) {
      State st = state.get(m.customerId());
      if (st == null) throw BusinessException.notFound("Cliente");
      if (!st.active()) {
        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CUSTOMER_INACTIVE", "El cliente está de baja");
      }
      long balance = running.getOrDefault(m.customerId(), st.balance());
      long next;
      try {
        next = Math.addExact(balance, m.signedCents());
      } catch (ArithmeticException e) {
        throw BusinessException.conflict("BALANCE_OUT_OF_RANGE",
            "El saldo acumulado queda fuera del rango permitido. Revisa los importes y vuelve a subir el fichero");
      }
      running.put(m.customerId(), next);
      inserts.add(new Object[] {m.customerId(), m.type().name(), m.signedCents(), next, m.key().toString(),
          m.note(), Source.IMPORT.name(), importJobId, actor.login(), actor.name(), m.createdAt()});
    }
    String insert = """
        INSERT INTO ledger_entry(customer_id,type,amount_cents,balance_after_cents,idempotency_key,
                                 note,source,import_job_id,actor_login,actor_name,created_at)
        VALUES (?,?,?,?,?,?,?,?,?,?,COALESCE(?, CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')))
        """;
    for (int i = 0; i < inserts.size(); i += 5000) {
      jdbc.batchUpdate(insert, inserts.subList(i, Math.min(i + 5000, inserts.size())));
    }
    List<Object[]> updates = new java.util.ArrayList<>(running.size());
    running.forEach((id, bal) -> updates.add(new Object[] {bal, id}));
    jdbc.batchUpdate("""
        UPDATE customer_balance
           SET balance_cents = ?, version = version + 1,
               last_entry_at = CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z'),
               updated_at    = CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z')
         WHERE customer_id = ?
        """, updates);
  }

  public Result topUp(UUID k, long cust, long cents, String note, Actor a) {
    requirePositive(cents);
    return apply(new Cmd(k, cust, EntryType.TOPUP, cents, note, Source.UI, null, null), a);
  }

  public Result spend(UUID k, long cust, long cents, String note, Actor a) {
    requirePositive(cents);
    return apply(new Cmd(k, cust, EntryType.SPEND, -cents, note, Source.UI, null, null), a);
  }

  public Result refund(UUID k, long cust, long cents, String note, Actor a) {
    requirePositive(cents);
    requireNote(note);
    return apply(new Cmd(k, cust, EntryType.REFUND, -cents, note, Source.UI, null, null), a);
  }

  public Result adjust(UUID k, long cust, long signedCents, String note, Actor a) {
    if (signedCents == 0) throw BusinessException.validation("El ajuste no puede ser 0");
    requireNote(note);
    return apply(new Cmd(k, cust, EntryType.ADJUST, signedCents, note, Source.UI, null, null), a);
  }

  @Transactional
  public Result reverse(UUID k, long entryId, String reason, Actor a) {
    requireNote(reason);
    var replay = findByKey(k);
    if (replay.isPresent()) {
      var e = replay.get();
      if (e.type() != EntryType.REVERSAL || e.reversesEntryId() == null || e.reversesEntryId() != entryId) {
        throw BusinessException.conflict("IDEMPOTENCY_CONFLICT",
            "La Idempotency-Key ya se usó con una operación distinta");
      }
      return new Result(e, true);
    }
    var orig = findByIdOpt(entryId).orElseThrow(() -> BusinessException.notFound("Movimiento"));
    if (orig.type() == EntryType.REVERSAL) {
      throw BusinessException.conflict("ALREADY_A_REVERSAL", "No se puede anular una anulación");
    }
    Integer n = jdbc.queryForObject(
        "SELECT COUNT(*) FROM ledger_entry WHERE reverses_entry_id = ?", Integer.class, entryId);
    if (n != null && n > 0) {
      throw BusinessException.conflict("ALREADY_REVERSED", "El movimiento ya está anulado");
    }
    return apply(new Cmd(k, orig.customerId(), EntryType.REVERSAL, -orig.amountCents(), reason,
        Source.UI, orig.id(), null), a);
  }

  public Optional<LedgerEntry> findByKey(UUID key) {
    return jdbc.query("SELECT * FROM ledger_entry WHERE idempotency_key = ?", MAPPER, key.toString())
        .stream().findFirst();
  }

  public Optional<LedgerEntry> findByIdOpt(long id) {
    return jdbc.query("SELECT * FROM ledger_entry WHERE id = ?", MAPPER, id).stream().findFirst();
  }

  public LedgerEntry findById(long id) {
    return findByIdOpt(id).orElseThrow(() -> BusinessException.notFound("Movimiento"));
  }

  public void recalculate(long customerId) {
    long balance = 0;
    var entries = jdbc.query("SELECT * FROM ledger_entry WHERE customer_id=? ORDER BY created_at,id", MAPPER, customerId);
    for (var entry : entries) {
      balance = Math.addExact(balance, entry.amountCents());
      jdbc.update("UPDATE ledger_entry SET balance_after_cents=? WHERE id=?", balance, entry.id());
    }
    jdbc.update("UPDATE customer_balance SET balance_cents=?, version=version+1, last_entry_at=?, updated_at=? WHERE customer_id=?",
        balance, entries.isEmpty() ? null : entries.get(entries.size()-1).createdAt(),
        com.papeleria.common.TimeRange.format(java.time.Instant.now()), customerId);
  }

  public LedgerEntry correct(long id, EntryType type, Actor actor) {
    var old = findById(id);
    requireEditable(old);
    if (type != EntryType.TOPUP && type != EntryType.SPEND && type != EntryType.REFUND && type != EntryType.ADJUST)
      throw BusinessException.validation("Tipo de movimiento no válido");
    if (type == EntryType.REFUND || type == EntryType.ADJUST) requireNote(old.note());
    long amount = type == EntryType.TOPUP ? Math.abs(old.amountCents())
        : type == EntryType.ADJUST ? old.amountCents() : -Math.abs(old.amountCents());
    jdbc.update("UPDATE ledger_entry SET type=?, amount_cents=? WHERE id=?", type.name(), amount, id);
    recalculate(old.customerId());
    var updated = findById(id);
    audit.record("LEDGER_CORRECTED", "ledger_entry", id, old, updated, actor);
    return updated;
  }

  public LedgerEntry correctDate(long id, String date, Actor actor) {
    var old = findById(id);
    requireEditable(old);
    String timestamp;
    try {
      if (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}"))
        throw new java.time.DateTimeException("Fecha requerida");
      var day = java.time.LocalDate.parse(date);
      if (day.getYear() < 1) throw new java.time.DateTimeException("Año no válido");
      var original = java.time.Instant.parse(old.createdAt())
          .atZone(com.papeleria.common.TimeRange.ZONE);
      timestamp = com.papeleria.common.TimeRange.format(java.time.ZonedDateTime.ofLocal(
          day.atTime(original.toLocalTime()), com.papeleria.common.TimeRange.ZONE,
          original.getOffset()).toInstant());
    } catch (java.time.DateTimeException e) {
      throw BusinessException.validation("Fecha no válida");
    }
    if (timestamp.equals(old.createdAt())) return old;
    jdbc.update("UPDATE ledger_entry SET created_at=? WHERE id=?", timestamp, id);
    recalculate(old.customerId());
    var updated = findById(id);
    audit.record("LEDGER_DATE_CORRECTED", "ledger_entry", id, old, updated, actor);
    return updated;
  }

  private void requireEditable(LedgerEntry entry) {
    if (entry.type() == EntryType.REVERSAL || jdbc.queryForObject(
        "SELECT COUNT(*) FROM ledger_entry WHERE reverses_entry_id=?", Integer.class, entry.id()) > 0)
      throw BusinessException.conflict("LINKED_REVERSAL", "No se puede modificar un movimiento vinculado a una anulación");
  }

  public void delete(long id, Actor actor) {
    var old = findById(id);
    requireEditable(old);
    jdbc.update("DELETE FROM ledger_entry WHERE id=?", id);
    recalculate(old.customerId());
    audit.record("LEDGER_DELETED", "ledger_entry", id, old, null, actor);
  }

  public void deleteCustomer(long id, Actor actor) {
    var customer = jdbc.queryForList("SELECT * FROM customer WHERE id=?", id);
    if (customer.isEmpty()) throw BusinessException.notFound("Cliente");
    var entries = jdbc.query("SELECT * FROM ledger_entry WHERE customer_id=? ORDER BY id", MAPPER, id);
    Long balance = jdbc.queryForObject("SELECT balance_cents FROM customer_balance WHERE customer_id=?", Long.class, id);
    audit.record("CUSTOMER_DELETED", "customer", id,
        Map.of("customer", customer.get(0), "balanceCents", balance, "movements", entries), null, actor);
    // Remove reversals before originals to respect their self-referencing foreign key.
    jdbc.update("DELETE FROM ledger_entry WHERE customer_id=? AND reverses_entry_id IS NOT NULL", id);
    jdbc.update("DELETE FROM ledger_entry WHERE customer_id=?", id);
    jdbc.update("DELETE FROM customer_balance WHERE customer_id=?", id);
    jdbc.update("DELETE FROM customer WHERE id=?", id);
  }

  public void merge(long source, long target, Actor actor) {
    if (source == target) throw BusinessException.validation("Selecciona un cliente diferente");
    var customers = jdbc.queryForList("SELECT * FROM customer WHERE id IN (?,?)", source, target);
    if (customers.size() != 2) throw BusinessException.notFound("Cliente");
    var active = jdbc.queryForObject("SELECT active FROM customer WHERE id=?", Integer.class, target);
    if (active == null || active == 0) throw BusinessException.validation("El destino debe estar activo");
    int count = jdbc.update("UPDATE ledger_entry SET customer_id=? WHERE customer_id=?", target, source);
    recalculate(target);
    jdbc.update("DELETE FROM customer_balance WHERE customer_id=?", source);
    jdbc.update("DELETE FROM customer WHERE id=?", source);
    audit.record("CUSTOMERS_MERGED", "customer", source, customers,
        Map.of("targetId", target, "movements", count), actor);
  }

  public Result dated(UUID key, long customerId, EntryType type, long cents, String note, String date, Actor actor) {
    if (type == EntryType.REVERSAL) throw BusinessException.validation("Tipo no válido");
    if (type == EntryType.ADJUST) { if (cents == 0) throw BusinessException.validation("Importe no válido"); requireNote(note); }
    else requirePositive(cents);
    if (type == EntryType.REFUND) requireNote(note);
    String timestamp = date == null ? null : com.papeleria.common.TimeRange.from(date);
    long amount = type == EntryType.SPEND || type == EntryType.REFUND ? -cents : cents;
    var result = apply(new Cmd(key, customerId, type, amount, note, Source.UI, null, null), actor);
    if (result.replay() && timestamp != null && !timestamp.equals(result.entry().createdAt()))
      throw BusinessException.conflict("IDEMPOTENCY_CONFLICT", "La clave ya se utilizó con otra fecha");
    if (!result.replay() && timestamp != null) {
      jdbc.update("UPDATE ledger_entry SET created_at=? WHERE id=?", timestamp, result.entry().id());
      audit.record("LEDGER_DATE_SET", "ledger_entry", result.entry().id(), null, Map.of("createdAt", timestamp), actor);
    }
    if (!result.replay()) recalculate(customerId);
    return new Result(findById(result.entry().id()), result.replay());
  }

  private static void requirePositive(long cents) {
    if (cents <= 0) throw BusinessException.validation("El importe debe ser mayor que 0");
  }

  private static void requireNote(String note) {
    if (note == null || note.isBlank()) throw BusinessException.validation("La nota/motivo es obligatoria");
  }

  public record Page(List<LedgerEntry> items, long total, int page, int size) {}
}

