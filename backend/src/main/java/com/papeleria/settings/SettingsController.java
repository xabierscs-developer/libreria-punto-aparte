package com.papeleria.settings;

import com.papeleria.contract.api.SettingsApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.common.RequestContext;
import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SettingsController implements SettingsApi {
  private final SettingsService settings;

  public SettingsController(SettingsService settings) { this.settings = settings; }

  @Override
  public ResponseEntity<Map<String, String>> getSettings() { return ResponseEntity.ok(settings.all()); }

  @Override
  public ResponseEntity<Map<String, String>> updateSettings(Map<String, String> body) {
    return ResponseEntity.ok(settings.update(body, RequestContext.actor()));
  }
}
