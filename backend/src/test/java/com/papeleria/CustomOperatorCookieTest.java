package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.papeleria.auth.AuthService;
import com.papeleria.auth.AuthModels.LoginInput;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class CustomOperatorCookieTest {
  @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
    MySqlTestDatabase.configure(r);r.add("papeleria.session-cookie",()->"papeleria_session_pre");r.add("app.allowed-hosts",()->"localhost");
  }
  @Autowired WebApplicationContext context;
  @Autowired AuthService auth;
  @Test void preCookieDoesNotAuthenticateUsingProductionCookieName() throws Exception {
    var login=auth.login(new LoginInput("admin","abc123."),"test");
    assertThat(auth.cookieName()).isEqualTo("papeleria_session_pre");
    var mvc=MockMvcBuilders.webAppContextSetup(context).defaultRequest(get("/").header("Host","localhost"))
        .addFilters(context.getBean(com.papeleria.common.LocalOnlyFilter.class),context.getBean(com.papeleria.common.ActorFilter.class)).build();
    mvc.perform(get("/api/v1/auth/session").cookie(new Cookie(auth.cookieName(),login.token()))).andExpect(status().isOk());
    mvc.perform(get("/api/v1/auth/session").cookie(new Cookie(AuthService.COOKIE,login.token()))).andExpect(status().isUnauthorized());
  }
}
