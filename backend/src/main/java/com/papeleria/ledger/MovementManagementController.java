package com.papeleria.ledger;

import com.papeleria.common.RequestContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("${openapi.libreraPuntoAparte.base-path:/api/v1}")
public class MovementManagementController {
  private final LedgerService ledger;
  public MovementManagementController(LedgerService ledger) { this.ledger = ledger; }
  public record TypeInput(@NotNull EntryType type) {}
  public record MovementInput(@NotNull EntryType type, long amountCents, @Size(max=500) String note, String date) {}
  @PatchMapping("/ledger/{id}/type")
  public LedgerEntry correct(@PathVariable long id, @Valid @RequestBody TypeInput input) {
    return ledger.correct(id, input.type(), RequestContext.actor());
  }
  @DeleteMapping("/ledger/{id}")
  public void delete(@PathVariable long id) { ledger.delete(id, RequestContext.actor()); }
  @DeleteMapping("/customers/{id}")
  public void deleteCustomer(@PathVariable long id) { ledger.deleteCustomer(id, RequestContext.actor()); }
  @PostMapping("/customers/{source}/merge/{target}")
  public void merge(@PathVariable long source, @PathVariable long target) { ledger.merge(source, target, RequestContext.actor()); }
  @PostMapping("/customers/{id}/movements")
  public LedgerEntry create(@PathVariable long id, @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody MovementInput input) {
    return ledger.dated(key, id, input.type(), input.amountCents(), input.note(), input.date(), RequestContext.actor()).entry();
  }
}
