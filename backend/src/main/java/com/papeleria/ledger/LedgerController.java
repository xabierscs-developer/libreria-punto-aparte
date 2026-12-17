package com.papeleria.ledger;

import com.papeleria.contract.api.LedgerApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.common.BusinessException;
import com.papeleria.common.RequestContext;
import com.papeleria.common.TimeRange;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LedgerController implements LedgerApi {
  private final LedgerService ledger;
  private final LedgerQueries queries;

  public LedgerController(LedgerService ledger, LedgerQueries queries) {
    this.ledger = ledger;
    this.queries = queries;
  }

  public record MoneyReq(@Positive long amountCents, @Size(max = 500) String note) {}
  public record NoteMoneyReq(@Positive long amountCents, @NotBlank @Size(max = 500) String note) {}
  public record AdjustReq(long amountCents, @NotBlank @Size(max = 500) String note) {}
  public record ReasonReq(@NotBlank @Size(max = 500) String reason) {}

  @Override
  public ResponseEntity<LedgerEntry> createTopups(Long id, UUID key,
                                           MoneyReq r) {
    return respond(ledger.topUp(key, id, r.amountCents(), r.note(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<LedgerEntry> createSpends(Long id, UUID key,
                                           MoneyReq r) {
    return respond(ledger.spend(key, id, r.amountCents(), r.note(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<LedgerEntry> createRefunds(Long id, UUID key,
                                            NoteMoneyReq r) {
    return respond(ledger.refund(key, id, r.amountCents(), r.note(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<LedgerEntry> createAdjustments(Long id, UUID key,
                                            AdjustReq r) {
    return respond(ledger.adjust(key, id, r.amountCents(), r.note(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<LedgerEntry> reverseEntry(Long entryId,
                                             UUID key,
                                             ReasonReq r) {
    return respond(ledger.reverse(key, entryId, r.reason(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<LedgerQueries.Result> listLedger(Long customerId,
                                   String customerName,
                                   String from,
                                   String to,
                                   EntryType type,
                                   Long min,
                                   Long max,
                                   String actor,
                                   Integer page,
                                   Integer size) {
    return ResponseEntity.ok(queries.search(new LedgerQueries.Filter(customerId, customerName, TimeRange.from(from), TimeRange.to(to),
        type, min, max, actor), page, size));
  }

  @Override
  public ResponseEntity<LedgerEntry> getLedgerEntry(Long id) {
    return ResponseEntity.ok(ledger.findById(id));
  }

  private static ResponseEntity<LedgerEntry> respond(LedgerService.Result r) {
    var b = ResponseEntity.status(r.replay() ? HttpStatus.OK : HttpStatus.CREATED);
    if (r.replay()) b.header("Idempotent-Replay", "true");
    return b.body(r.entry());
  }

}
