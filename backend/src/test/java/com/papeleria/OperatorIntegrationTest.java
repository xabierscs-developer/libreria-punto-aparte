package com.papeleria;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.papeleria.auth.AuthModels.*;
import com.papeleria.auth.AuthService;
import jakarta.servlet.http.Cookie;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class OperatorIntegrationTest {
  @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
    MySqlTestDatabase.configure(r);r.add("app.allowed-hosts",()->"localhost,servidor.ts.net");
  }
  @Autowired WebApplicationContext context;
  @Autowired JdbcTemplate jdbc;
  @Autowired AuthService auth;
  private final ObjectMapper json=new ObjectMapper();
  private MockMvc mvc;
  private static final String PASS="Una-pass-segura-2026";
  @BeforeEach void setup() {
    jdbc.update("DELETE FROM auth_session");jdbc.update("DELETE FROM auth_recovery");jdbc.update("DELETE FROM auth_account");jdbc.update("DELETE FROM auth_attempt");
    jdbc.update("UPDATE auth_bootstrap SET initialized=FALSE");auth.bootstrap();
    mvc=MockMvcBuilders.webAppContextSetup(context).defaultRequest(get("/").header("Host","localhost"))
        .addFilters(context.getBean(com.papeleria.common.LocalOnlyFilter.class),context.getBean(com.papeleria.common.ActorFilter.class)).build();
  }
  private MockHttpServletRequestBuilder mutation(MockHttpServletRequestBuilder b) { return b.header("X-Requested-With","papeleria-ui").contentType(MediaType.APPLICATION_JSON); }
  private Cookie cookie(AuthService.Issued i) {return new Cookie(auth.cookieName(),i.token());}
  private AuthService.Issued admin() { var i=auth.login(new LoginInput("admin","abc123."),"setup");return auth.change(i.session().user().id(),new PasswordInput("abc123.",PASS),"setup"); }
  @Test void publicHealthDoesNotExposeOperationalDetails() throws Exception {
    mvc.perform(get("/api/v1/health")).andExpect(status().isOk())
        .andExpect(jsonPath("$.reconciliation").value("pending"))
        .andExpect(jsonPath("$.backup.lastError").doesNotExist());
  }
  @Test void firstLoginForcesChangeAndCreatesPersistentRevocableSession() throws Exception {
    mvc.perform(get("/api/v1/customers")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/me").cookie(new Cookie("papeleria_operator",UUID.randomUUID().toString())))
        .andExpect(status().isUnauthorized());
    var response=mvc.perform(mutation(post("/api/v1/auth/login")).secure(true).content("{\"username\":\"admin\",\"password\":\"abc123.\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.user.mustChangePassword").value(true)).andReturn().getResponse();
    assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly","Secure","SameSite=Strict","Max-Age=600");
    var limited=new Cookie(auth.cookieName(),response.getCookie(auth.cookieName()).getValue());
    mvc.perform(get("/api/v1/customers").cookie(limited)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
    mvc.perform(mutation(post("/api/v1/auth/password")).cookie(limited).content(json.writeValueAsString(new PasswordInput("abc123.",PASS))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.user.mustChangePassword").value(false)).andExpect(header().string("Set-Cookie",org.hamcrest.Matchers.containsString("Max-Age=86400")));
    mvc.perform(get("/api/v1/auth/session").cookie(limited)).andExpect(status().isUnauthorized());
    assertThatThrownBy(()->auth.login(new LoginInput("admin","abc123."),"test")).isInstanceOf(com.papeleria.common.BusinessException.class);
    auth.bootstrap();assertThat(auth.login(new LoginInput("admin",PASS),"test").session().user().mustChangePassword()).isFalse();
    assertThat(jdbc.queryForObject("SELECT password_hash FROM auth_account WHERE username='admin'",String.class)).startsWith("$argon2id$").doesNotContain(PASS);
  }
  @Test void recoveryCodeIsSingleUseAndRevokesSessions() throws Exception {
    var a=admin();var codes=auth.codes(a.session().user().id(),PASS,"test");
    String replacement="Otra-pass-segura-2026";
    auth.recover(new RecoveryInput("admin",codes.codes().getFirst(),replacement),"test");
    assertThat(auth.session(a.token())).isEmpty();
    assertThatThrownBy(()->auth.recover(new RecoveryInput("admin",codes.codes().getFirst(),"Tercera-pass-2026"),"test")).isInstanceOf(com.papeleria.common.BusinessException.class);
    var next=auth.login(new LoginInput("admin",replacement),"test");
    auth.codes(next.session().user().id(),replacement,"test");
    assertThatThrownBy(()->auth.recover(new RecoveryInput("admin",codes.codes().get(1),PASS),"test")).isInstanceOf(com.papeleria.common.BusinessException.class);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action='PASSWORD_RECOVERED'",Integer.class)).isPositive();
  }
  @Test void permissionsAreEnforcedAndPasswordResetInvalidatesCodesAndSessions() throws Exception {
    var a=admin();
    var user=auth.create(new AccountInput("lector","Lector",PASS,"READER",List.of("READ")),a.session().user().id());
    var tmp=auth.login(new LoginInput("lector",PASS),"test");
    var r=auth.change(user.id(),new PasswordInput(PASS,"Lector-pass-nueva-2026"),"test");
    auth.codes(user.id(),"Lector-pass-nueva-2026","test");
    mvc.perform(get("/api/v1/customers").cookie(cookie(r))).andExpect(status().isOk());
    mvc.perform(get("/api/v1/users").cookie(cookie(r))).andExpect(status().isForbidden());
    mvc.perform(mutation(post("/api/v1/customers")).cookie(cookie(r)).content("{\"name\":\"Prohibido\"}")).andExpect(status().isForbidden());
    mvc.perform(mutation(post("/api/v1/operators")).cookie(cookie(r)).content("{\"name\":\"admin\"}")).andExpect(status().isGone());
    auth.reset(user.id(),"Temporal-nueva-2026",a.session().user().id());
    assertThat(auth.session(tmp.token())).isEmpty();assertThat(auth.session(r.token())).isEmpty();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM auth_recovery WHERE account_id=?",Integer.class,user.id())).isZero();
    assertThat(auth.login(new LoginInput("lector","Temporal-nueva-2026"),"test").session().user().mustChangePassword()).isTrue();
  }
  @Test void lastAdministratorCannotBeDisabledOrDemoted() {
    var a=admin().session().user();
    assertThatThrownBy(()->auth.update(a.id(),new AccountUpdate(a.name(),false,"ADMIN",List.of()),a.id())).hasMessageContaining("administrador activo");
    assertThatThrownBy(()->auth.update(a.id(),new AccountUpdate(a.name(),true,"READER",List.of("READ")),a.id())).hasMessageContaining("administrador activo");
  }
  @Test void expirationLogoutAndDisablingRevokeAccess() throws Exception {
    var a=admin();
    jdbc.update("UPDATE auth_session SET expires_at=0 WHERE token_hash=?",AuthService.digest(a.token()));
    mvc.perform(get("/api/v1/auth/session").cookie(cookie(a))).andExpect(status().isUnauthorized());
    var next=auth.login(new LoginInput("admin",PASS),"test");
    mvc.perform(mutation(post("/api/v1/auth/logout")).cookie(cookie(next))).andExpect(status().isNoContent());
    assertThat(auth.session(next.token())).isEmpty();
    var u=auth.create(new AccountInput("inactivo","Inactivo",PASS,"READER",List.of("READ")),a.session().user().id());
    var login=auth.login(new LoginInput(u.username(),PASS),"test");
    auth.update(u.id(),new AccountUpdate(u.name(),false,"READER",List.of("READ")),a.session().user().id());
    assertThat(auth.session(login.token())).isEmpty();
    assertThatThrownBy(()->auth.login(new LoginInput(u.username(),PASS),"test")).isInstanceOf(com.papeleria.common.BusinessException.class);
  }
  @Test void oldOperatorsKeepTheirStableIdentityAndSharedData() throws Exception {
    var a=admin();var old=context.getBean(com.papeleria.operator.OperatorService.class).identify("Operario histórico");
    var u=auth.create(new AccountInput("historico",old.name(),PASS,"OPERATOR",List.of("READ","WRITE")),a.session().user().id());
    assertThat(auth.operator(u.id()).id()).isEqualTo(old.id());
    var login=auth.login(new LoginInput(u.username(),PASS),"test");
    var ready=auth.change(u.id(),new PasswordInput(PASS,"Historico-nueva-2026"),"test");
    var response=mvc.perform(mutation(post("/api/v1/customers")).cookie(cookie(ready)).content("{\"name\":\"Cliente compartido\"}"))
        .andExpect(status().isCreated()).andReturn().getResponse();
    long id=json.readTree(response.getContentAsString()).get("id").asLong();
    mvc.perform(get("/api/v1/customers/"+id).cookie(cookie(a))).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Cliente compartido"));
    assertThat(jdbc.queryForObject("SELECT actor_login FROM audit_log WHERE entity='customer' AND entity_id=?",String.class,String.valueOf(id))).isEqualTo("operator:"+old.id());
  }
  @Test void repeatedFailuresAreThrottledAndOriginProtectionStillApplies() throws Exception {
    for(int i=0;i<10;i++) mvc.perform(mutation(post("/api/v1/auth/login")).content("{\"username\":\"admin\",\"password\":\"incorrecta\"}")).andExpect(status().isUnauthorized());
    mvc.perform(mutation(post("/api/v1/auth/login")).content("{\"username\":\"admin\",\"password\":\"abc123.\"}")).andExpect(status().isTooManyRequests());
    mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
    mvc.perform(mutation(post("/api/v1/auth/login")).header("Origin","https://evil.com").content("{}")).andExpect(status().isForbidden());
  }
  @Test void emergencyRecoveryDoesNotResetPasswordOrReopenSessions() {
    var a=admin();String code=auth.emergencyCode();assertThat(auth.session(a.token())).isEmpty();
    auth.recover(new RecoveryInput("admin",code,"Emergencia-nueva-2026"),"test");
    var recovered=auth.login(new LoginInput("admin","Emergencia-nueva-2026"),"test").session();
    assertThat(recovered.user().mustChangePassword()).isFalse();
    assertThat(recovered.recoveryCodesNeeded()).isTrue();
  }
}
