package com.papeleria.customer;

import com.papeleria.contract.api.CustomersApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.common.BusinessException;
import com.papeleria.common.RequestContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CustomerController implements CustomersApi {
  private final CustomerService service;

  public CustomerController(CustomerService service) { this.service = service; }

  public record CustomerReq(
      @Size(max = 40) String code,
      @NotBlank @Size(max = 200) String name,
      @Size(max = 30) String phone,
      @Size(max = 30) String document,
      @Size(max = 1000) String notes) {
    CustomerService.Input toInput() { return new CustomerService.Input(code, name, phone, document, notes); }
  }

  @Override
  public ResponseEntity<CustomerService.Page> listCustomers(String q,
                                   Boolean active,
                                   Boolean lowBalance,
                                   Integer inactiveDays,
                                   String sort, Integer page, Integer size) {
    return ResponseEntity.ok(service.list(q, active, lowBalance, inactiveDays, page, size, sort));
  }

  @Override
  public ResponseEntity<List<com.papeleria.contract.model.Suggestion>> suggestCustomers(String q) {
    return ResponseEntity.ok(service.suggest(q).stream().map(row -> new com.papeleria.contract.model.Suggestion()
        .id(((Number) row.get("id")).longValue()).code((String) row.get("code"))
        .name((String) row.get("name")).phone((String) row.get("phone"))
        .balanceCents(((Number) row.get("balanceCents")).longValue())).toList());
  }

  @Override
  public ResponseEntity<Customer> createCustomer(CustomerReq r) {
    return ResponseEntity.status(HttpStatus.CREATED).body(service.create(r.toInput(), RequestContext.actor()));
  }

  @Override
  public ResponseEntity<Customer> getCustomer(Long id) {
    var c = service.get(id);
    return ResponseEntity.ok(c);
  }

  @Override
  public ResponseEntity<Customer> updateCustomer(Long id, String ifMatch,
                                         CustomerReq r) {
    long version;
    try {
      version = Long.parseLong(ifMatch.replace("\"", "").replace("W/", "").strip());
    } catch (NumberFormatException e) {
      throw BusinessException.validation("If-Match debe ser la versión del cliente");
    }
    var c = service.update(id, version, r.toInput(), RequestContext.actor());
    return ResponseEntity.ok(c);
  }

  @Override
  public ResponseEntity<Customer> deactivateCustomer(Long id) {
    return ResponseEntity.ok(service.setActive(id, false, RequestContext.actor()));
  }

  @Override
  public ResponseEntity<Customer> reactivateCustomer(Long id) {
    return ResponseEntity.ok(service.setActive(id, true, RequestContext.actor()));
  }
}
