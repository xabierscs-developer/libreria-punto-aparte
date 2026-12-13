package com.papeleria.operator;

import com.papeleria.contract.api.OperatorsApi;
import org.springframework.http.ResponseEntity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OperatorController implements OperatorsApi {
  private final OperatorService operators;
  private final HttpServletRequest request;
  private final HttpServletResponse response;
  public OperatorController(OperatorService operators, HttpServletRequest request, HttpServletResponse response) {
    this.operators = operators;
    this.request = request;
    this.response = response;
  }
  public record Me(String id, String login, String name, boolean operatorRequired) {}
  public record IdentifyRequest(@NotBlank @Size(max = 100) String name) {}
  @Override
  public ResponseEntity<Me> getMe() {
    var operator = (OperatorService.Operator) request.getAttribute(OperatorService.REQUEST_ATTRIBUTE);
    return ResponseEntity.ok(operator == null ? new Me(null, null, null, true) : identity(operator));
  }
  @Override
  public ResponseEntity<Me> identifyOperator(IdentifyRequest body) {
    var operator = operators.identify(body.name());
    var cookie = ResponseCookie.from(operators.cookieName(), operator.id())
        .httpOnly(true).secure(request.isSecure()).sameSite("Lax").path("/")
        .maxAge(Duration.ofDays(365)).build();
    response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    return ResponseEntity.ok(identity(operator));
  }
  private Me identity(OperatorService.Operator operator) {
    return new Me(operator.id(), operator.actor().login(), operator.name(), false);
  }
}
