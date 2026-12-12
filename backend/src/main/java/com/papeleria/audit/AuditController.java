package com.papeleria.audit;

import com.papeleria.contract.api.AuditApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.common.TimeRange;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuditController implements AuditApi {
  private final AuditQueries queries;

  public AuditController(AuditQueries queries) { this.queries = queries; }

  @Override
  public ResponseEntity<AuditQueries.Page> listAudit(String entity,
                                String id,
                                String actor,
                                String from,
                                String to,
                                Integer page,
                                Integer size) {
    return ResponseEntity.ok(queries.search(new AuditQueries.Filter(entity, id, actor, TimeRange.from(from), TimeRange.to(to)),
        page, size));
  }
}
