package com.papeleria.common;

import com.papeleria.operator.OperatorService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ActorFilter extends OncePerRequestFilter {
  private final OperatorService operators;
  public ActorFilter(OperatorService operators) { this.operators = operators; }
  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    if (!path.startsWith("/api/") || path.equals("/api/v1/health")) {
      chain.doFilter(request, response);
      return;
    }
    String id = null;
    if (request.getCookies() != null) {
      for (var cookie : request.getCookies()) {
        if (OperatorService.COOKIE.equals(cookie.getName())) id = cookie.getValue();
      }
    }
    var operator = operators.find(id);
    if (operator.isPresent()) {
      request.setAttribute(OperatorService.REQUEST_ATTRIBUTE, operator.get());
      request.setAttribute(RequestContext.ACTOR_ATTR, operator.get().actor());
    } else if (!path.equals("/api/v1/me") && !path.equals("/api/v1/operators")) {
      response.setStatus(428);
      response.setContentType("application/problem+json");
      response.getWriter().write("{\"status\":428,\"title\":\"OPERATOR_REQUIRED\",\"code\":\"OPERATOR_REQUIRED\",\"detail\":\"Indica el nombre del operario para continuar\"}");
      return;
    }
    chain.doFilter(request, response);
  }
}
