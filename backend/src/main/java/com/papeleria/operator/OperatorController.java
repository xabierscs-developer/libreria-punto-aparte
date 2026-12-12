package com.papeleria.operator;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OperatorController {
  private final OperatorService operators;
  public OperatorController(OperatorService operators) { this.operators = operators; }
  public record IdentifyRequest(@NotBlank @Size(max = 100) String name) {}
  @GetMapping("/me")
  public Map<String, Object> me(HttpServletRequest request) {
    var operator = (OperatorService.Operator) request.getAttribute(OperatorService.REQUEST_ATTRIBUTE);
    return operator == null ? Map.of("operatorRequired", true) : identity(operator);
  }
  @PostMapping("/operators")
  public Map<String, Object> identify(@RequestBody @Valid IdentifyRequest body,
                                     HttpServletRequest request, HttpServletResponse response) {
    var operator = operators.identify(body.name());
    var cookie = ResponseCookie.from(OperatorService.COOKIE, operator.id())
        .httpOnly(true).secure(request.isSecure()).sameSite("Lax").path("/")
        .maxAge(Duration.ofDays(365)).build();
    response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    return identity(operator);
  }
  private Map<String, Object> identity(OperatorService.Operator operator) {
    return Map.of("id", operator.id(), "login", operator.actor().login(),
        "name", operator.name(), "operatorRequired", false);
  }
}
