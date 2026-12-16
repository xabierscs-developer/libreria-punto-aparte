package com.papeleria;

import com.papeleria.auth.AuthService;
import com.papeleria.auth.AuthModels.*;
import jakarta.servlet.http.Cookie;
import java.util.WeakHashMap;
import org.springframework.web.context.WebApplicationContext;

final class TestAccounts {
  private static final WeakHashMap<AuthService,Cookie> sessions=new WeakHashMap<>();
  static synchronized Cookie admin(WebApplicationContext context) {
    var auth=context.getBean(AuthService.class);
    var cookie=sessions.get(auth);
    if(cookie!=null && auth.session(cookie.getValue()).isPresent()) return cookie;
    var issued=auth.login(new LoginInput("admin","abc123."),"test-suite");
    issued=auth.change(issued.session().user().id(),new PasswordInput("abc123.","Test-admin-password-2026"),"test-suite");
    cookie=new Cookie(auth.cookieName(),issued.token());sessions.put(auth,cookie);return cookie;
  }
}
