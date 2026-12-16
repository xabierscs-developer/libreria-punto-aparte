package com.papeleria.common;

import com.papeleria.auth.AuthController;
import com.papeleria.auth.AuthService;
import com.papeleria.operator.OperatorService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ActorFilter extends OncePerRequestFilter {
  private final AuthService auth;
  private final String basePath;
  public ActorFilter(AuthService auth,
      @org.springframework.beans.factory.annotation.Value("${openapi.libreraPuntoAparte.base-path:/api/v1}") String basePath) { this.auth=auth;this.basePath=basePath; }
  @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws ServletException,IOException {
    String path=req.getRequestURI();
    if(!path.startsWith(basePath+"/")) { chain.doFilter(req,res);return; }
    String route=path.substring(basePath.length());
    if((route.equals("/health") && req.getMethod().equals("GET"))
        || (Set.of("/auth/login","/auth/recover").contains(route) && req.getMethod().equals("POST"))) { chain.doFilter(req,res);return; }
    var session=auth.session(AuthController.token(req,auth.cookieName()));
    if(session.isEmpty()) { deny(res,401,"SESSION_REQUIRED","Inicia sesión para continuar");return; }
    var s=session.get();req.setAttribute("auth.session",s);
    var operator=auth.operator(s.user().id());
    req.setAttribute(OperatorService.REQUEST_ATTRIBUTE,operator);req.setAttribute(RequestContext.ACTOR_ATTR,operator.actor());
    if(s.user().mustChangePassword() && !Set.of("/auth/password","/auth/logout","/auth/session").contains(route)) {
      deny(res,403,"PASSWORD_CHANGE_REQUIRED","Debes cambiar la contraseña temporal");return;
    }
    String permission=permission(route,req.getMethod());
    if(permission!=null && !s.user().permissions().contains(permission)) { deny(res,403,"FORBIDDEN","No tienes permiso para esta operación");return; }
    chain.doFilter(req,res);
  }
  public static String permission(String route,String method) {
    if(route.equals("/users") || route.startsWith("/users/")) return "USERS_MANAGE";
    if(route.startsWith("/auth/") || route.equals("/me") || route.equals("/operators")) return null;
    if(route.contains("import")) return "IMPORT";
    if(route.contains("audit")) return "AUDIT";
    if(route.contains("backup") || route.contains("settings")) return "SETTINGS";
    if(route.contains("export")) return "EXPORT";
    return Set.of("GET","HEAD","OPTIONS").contains(method)?"READ":"WRITE";
  }
  private void deny(HttpServletResponse res,int status,String code,String detail) throws IOException {
    res.setStatus(status);res.setContentType("application/problem+json");
    res.getWriter().write("{\"status\":"+status+",\"title\":\""+code+"\",\"code\":\""+code+"\",\"detail\":\""+detail+"\"}");
  }
}
