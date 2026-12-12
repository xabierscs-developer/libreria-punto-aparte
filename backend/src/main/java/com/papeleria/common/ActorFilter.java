package com.papeleria.common;

import com.papeleria.operator.OperatorService;
import com.papeleria.contract.api.HealthApi;
import com.papeleria.contract.api.OperatorsApi;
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
  private final String basePath;
  public ActorFilter(OperatorService operators,
      @org.springframework.beans.factory.annotation.Value("${openapi.libreraPuntoAparte.base-path:/api/v1}") String basePath) {
    this.operators = operators;
    this.basePath = basePath;
  }
  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    if (!path.startsWith(basePath + "/") || path.equals(basePath + HealthApi.PATH_GET_HEALTH)) {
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
    } else if (!path.equals(basePath + OperatorsApi.PATH_GET_ME)
        && !path.equals(basePath + OperatorsApi.PATH_IDENTIFY_OPERATOR)) {
      response.setStatus(428);
      response.setContentType("application/problem+json");
      response.getWriter().write("{\"status\":428,\"title\":\"OPERATOR_REQUIRED\",\"code\":\"OPERATOR_REQUIRED\",\"detail\":\"Indica el nombre del operario para continuar\"}");
      return;
    }
    chain.doFilter(request, response);
  }
}
