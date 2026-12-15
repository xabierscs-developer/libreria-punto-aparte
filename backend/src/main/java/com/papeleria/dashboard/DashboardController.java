package com.papeleria.dashboard;

import com.papeleria.contract.api.DashboardApi;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DashboardController implements DashboardApi {
  public static final class DashboardResponse extends java.util.LinkedHashMap<String, Object> {
    public DashboardResponse(Map<String, Object> values) { super(values); }
  }
  private final DashboardQueries queries;

  public DashboardController(DashboardQueries queries) { this.queries = queries; }

  @Override
  public ResponseEntity<DashboardResponse> getDashboardSummary(String from,
                                     String to) {
    return ResponseEntity.ok(new DashboardResponse(queries.summary(from, to)));
  }
}
