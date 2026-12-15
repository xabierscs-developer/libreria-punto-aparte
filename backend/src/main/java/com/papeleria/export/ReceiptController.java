package com.papeleria.export;

import com.papeleria.contract.api.ReceiptsApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.customer.CustomerService;
import com.papeleria.ledger.LedgerService;
import com.papeleria.settings.SettingsService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReceiptController implements ReceiptsApi {
  private final LedgerService ledger;
  private final CustomerService customers;
  private final SettingsService settings;

  public ReceiptController(LedgerService ledger, CustomerService customers, SettingsService settings) {
    this.ledger = ledger;
    this.customers = customers;
    this.settings = settings;
  }

  public record Receipt(String businessName, String footer, com.papeleria.ledger.LedgerEntry entry, Map<String, Object> customer) {}

  @Override
  public ResponseEntity<Receipt> getReceipt(Long id) {
    var e = ledger.findById(id);
    var c = customers.get(e.customerId());
    var s = settings.all();
    return ResponseEntity.ok(new Receipt(s.get("business_name"), s.get("ticket_footer"), e,
        Map.of("id", c.id(), "code", c.code(), "name", c.name())));
  }
}
