package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.papeleria.operator.OperatorService;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class OperatorIntegrationTest {
  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    MySqlTestDatabase.configure(registry);
    registry.add("app.allowed-hosts", () -> "localhost,servidor.ts.net");
  }
  @Autowired WebApplicationContext context;
  @Autowired JdbcTemplate jdbc;
  private final ObjectMapper json = new ObjectMapper();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context)
        .defaultRequest(get("/").header("Host", "localhost"))
        .addFilters(context.getBean(com.papeleria.common.LocalOnlyFilter.class),
            context.getBean(com.papeleria.common.ActorFilter.class)).build();
  }
  private MockHttpServletRequestBuilder mutation(MockHttpServletRequestBuilder request) {
    return request.header("X-Requested-With", "papeleria-ui").contentType(MediaType.APPLICATION_JSON);
  }
  private Cookie identify(String name) throws Exception {
    var response = mvc.perform(mutation(post("/api/v1/operators"))
        .content(json.writeValueAsString(java.util.Map.of("name", name))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.operatorRequired").value(false))
        .andReturn().getResponse();
    assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly", "SameSite=Lax", "Max-Age=31536000");
    return new Cookie(OperatorService.COOKIE, json.readTree(response.getContentAsString()).get("id").asText());
  }

  @Test
  void firstAccessRequiresOperatorAndCookieRemembersName() throws Exception {
    mvc.perform(get("/api/v1/me")).andExpect(status().isOk())
        .andExpect(jsonPath("$.operatorRequired").value(true)).andExpect(jsonPath("$.name").doesNotExist());
    mvc.perform(get("/api/v1/customers")).andExpect(status().is(428));
    mvc.perform(mutation(post("/api/v1/customers")).content("{\"name\":\"Cliente\"}"))
        .andExpect(status().is(428)).andExpect(jsonPath("$.code").value("OPERATOR_REQUIRED"));
    var cookie = identify("  Laura   Pérez  ");
    mvc.perform(get("/api/v1/me").cookie(cookie)).andExpect(jsonPath("$.name").value("Laura Pérez"));
    assertThat(identify("laura pérez").getValue()).isEqualTo(cookie.getValue());
    mvc.perform(get("/api/v1/me").cookie(new Cookie(OperatorService.COOKIE, UUID.randomUUID().toString())))
        .andExpect(jsonPath("$.operatorRequired").value(true));
  }

  @Test
  void differentOperatorsAreRecordedOnMovementsAndAudit() throws Exception {
    var first = identify("Operario uno");
    var second = identify("Operario dos");
    var customerResponse = mvc.perform(mutation(post("/api/v1/customers")).cookie(first)
        .content("{\"name\":\"Cliente con operarios\"}"))
        .andExpect(status().isCreated()).andReturn().getResponse();
    long id = json.readTree(customerResponse.getContentAsString()).get("id").asLong();
    var credit = mvc.perform(mutation(post("/api/v1/customers/" + id + "/topups")).cookie(first)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content("{\"amountCents\":1000}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.actor").value("Operario uno"))
        .andReturn().getResponse();
    long entryId = json.readTree(credit.getContentAsString()).get("id").asLong();
    mvc.perform(mutation(post("/api/v1/customers/" + id + "/adjustments")).cookie(second)
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"amountCents\":-100,\"note\":\"Ajuste de caja\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.actor").value("Operario dos"));
    mvc.perform(get("/api/v1/ledger/" + entryId).cookie(second))
        .andExpect(jsonPath("$.actor").value("Operario uno"));
    assertThat(jdbc.queryForObject("SELECT actor_name FROM audit_log WHERE entity='customer' AND entity_id=?",
        String.class, String.valueOf(id))).isEqualTo("Operario uno");
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_setting WHERE `key` LIKE 'pin_%'", Integer.class)).isZero();
  }

  @Test
  void identityComesFromRegisteredOperatorAndNameIsValidated() throws Exception {
    mvc.perform(get("/api/v1/me").header("Tailscale-User-Login", "inventado@example.com")
        .header("Tailscale-User-Name", "Inventado")).andExpect(jsonPath("$.operatorRequired").value(true));
    for (String name : new String[]{" ", "x".repeat(101), "Ana\nOtra"}) {
      mvc.perform(mutation(post("/api/v1/operators")).content(json.writeValueAsString(java.util.Map.of("name", name))))
          .andExpect(status().isBadRequest());
    }
  }

  @Test
  void hostAndOriginRestrictionsStillApply() throws Exception {
    mvc.perform(get("/api/v1/me").header("Host", "evil.com")).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/operators").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(mutation(post("/api/v1/operators")).header("Origin", "https://evil.com").content("{}"))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN_ORIGIN"));
    mvc.perform(mutation(post("/api/v1/operators")).header("Host", "servidor.ts.net")
        .header("Origin", "https://servidor.ts.net").content("{\"name\":\"Ana\"}"))
        .andExpect(status().isOk());
  }

  @Test
  void duplicateCustomersAndBadParametersKeepTheirResponses() throws Exception {
    var operator = identify("Caja duplicados");
    String body = "{\"code\":\"DUP1\",\"name\":\"Uno\"}";
    mvc.perform(mutation(post("/api/v1/customers")).cookie(operator).content(body)).andExpect(status().isCreated());
    mvc.perform(mutation(post("/api/v1/customers")).cookie(operator).content(body)).andExpect(status().isConflict());
    mvc.perform(get("/api/v1/ledger?type=XXX").cookie(operator)).andExpect(status().isBadRequest());
  }
}
