package com.papeleria.ledger;

import com.papeleria.common.RequestContext;
import com.papeleria.contract.api.MovementManagementApi;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MovementManagementController implements MovementManagementApi {
  private final LedgerService ledger;
  public MovementManagementController(LedgerService ledger) { this.ledger = ledger; }
  public record DateInput(@jakarta.validation.constraints.NotBlank String date) {}
  public record TypeInput(@NotNull EntryType type) {}
  public record MovementInput(@NotNull EntryType type, long amountCents, @Size(max=500) String note, String date) {}

  @Override
  public ResponseEntity<LedgerEntry> correctMovementDate(Long id, DateInput input) {
    return ResponseEntity.ok(ledger.correctDate(id, input.date(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<LedgerEntry> correctMovementType(Long id, TypeInput input) {
    return ResponseEntity.ok(ledger.correct(id, input.type(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<Void> deleteMovement(Long id) {
    ledger.delete(id, RequestContext.actor());
    return ResponseEntity.ok().build();
  }

  @Override
  public ResponseEntity<Void> deleteCustomerPermanently(Long id) {
    ledger.deleteCustomer(id, RequestContext.actor());
    return ResponseEntity.ok().build();
  }

  @Override
  public ResponseEntity<Void> mergeCustomers(Long source, Long target) {
    ledger.merge(source, target, RequestContext.actor());
    return ResponseEntity.ok().build();
  }

  @Override
  public ResponseEntity<LedgerEntry> createDatedMovement(Long id, UUID key, MovementInput input) {
    return ResponseEntity.ok(ledger.dated(key, id, input.type(), input.amountCents(), input.note(), input.date(), RequestContext.actor()).entry());
  }
}
