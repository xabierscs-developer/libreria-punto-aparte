package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class MoneyFlowsApiTest {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    MySqlTestDatabase.configure(r);
    r.add("app.allowed-hosts", () -> "localhost");
  }

  static final ObjectMapper OM = new ObjectMapper();

  @Autowired WebApplicationContext ctx;
  @Autowired JdbcTemplate jdbc;
  MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(ctx)
        .defaultRequest(get("/").header("Host", "localhost").cookie(new jakarta.servlet.http.Cookie(
            com.papeleria.operator.OperatorService.COOKIE,
            ctx.getBean(com.papeleria.operator.OperatorService.class).identify("Operario pruebas").id())))
        .addFilters(ctx.getBean(com.papeleria.common.LocalOnlyFilter.class),
            ctx.getBean(com.papeleria.common.ActorFilter.class))
        .build();
  }

  static MockHttpServletRequestBuilder mut(MockHttpServletRequestBuilder b) {
    return b.header("X-Requested-With", "papeleria-ui");
  }

  JsonNode json(MvcResult r) throws Exception {
    return OM.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  long createCustomer(String code) throws Exception {
    return json(mvc.perform(mut(post("/api/v1/customers")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"code\":\"" + code + "\",\"name\":\"Cliente " + code + "\"}"))
        .andExpect(status().isCreated()).andReturn()).get("id").asLong();
  }

  MvcResult money(long customer, String kind, String body) throws Exception {
    return mvc.perform(mut(post("/api/v1/customers/" + customer + "/" + kind))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
  }

  long balance(long id) throws Exception {
    return json(mvc.perform(get("/api/v1/customers/" + id)).andExpect(status().isOk()).andReturn())
        .get("balanceCents").asLong();
  }

  int audit(String action, long entityId, String entity) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action=? AND entity=? AND entity_id=?",
        Integer.class, action, entity, String.valueOf(entityId));
  }

  @Test
  void managementRoutesCorrectDeleteMergeAndReportDebt() throws Exception {
    long source = createCustomer("MERGE-SRC"), target = createCustomer("MERGE-DST");
    var created = money(source, "movements", "{\"type\":\"TOPUP\",\"amountCents\":1000,\"date\":\"2025-01-02\"}");
    assertThat(created.getResponse().getStatus()).isEqualTo(200);
    long id = json(created).get("id").asLong();
    mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/ledger/" + id + "/type"))
        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"SPEND\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.amountCents").value(-1000));
    assertThat(balance(source)).isEqualTo(-1000);
    mvc.perform(get("/api/v1/dashboard/summary")).andExpect(status().isOk())
        .andExpect(jsonPath("$.pendingDebtCents").isNumber()).andExpect(jsonPath("$.availableBalanceCents").isNumber());
    mvc.perform(mut(post("/api/v1/customers/" + source + "/merge/" + target))).andExpect(status().isOk());
    assertThat(balance(target)).isEqualTo(-1000);
    mvc.perform(get("/api/v1/customers/" + source)).andExpect(status().isNotFound());
    mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/ledger/" + id)))
        .andExpect(status().isOk());
    assertThat(balance(target)).isZero();
    assertThat(audit("CUSTOMERS_MERGED", source, "customer")).isEqualTo(1);
  }

  @Test
  void deleteCustomerRemovesDebtAndLinkedReversalsAndKeepsAudit() throws Exception {
    long id = createCustomer("DELETE-ME"), other = createCustomer("KEEP-ME");
    var entry = json(money(id, "spends", "{\"amountCents\":500}"));
    mvc.perform(mut(post("/api/v1/ledger/" + entry.get("id").asLong() + "/reversal"))
        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
        .content("{\"reason\":\"Error\"}")).andExpect(status().isCreated());
    money(id, "spends", "{\"amountCents\":750}");
    mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/customers/" + id)))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/customers/" + id)).andExpect(status().isNotFound());
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entry WHERE customer_id=?", Integer.class, id)).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer_balance WHERE customer_id=?", Integer.class, id)).isZero();
    assertThat(balance(other)).isZero();
    assertThat(audit("CUSTOMER_DELETED", id, "customer")).isEqualTo(1);
  }

  @Test
  void staleIfMatchReturns409() throws Exception {
    long id = createCustomer("STALE1");
    var c = json(mvc.perform(get("/api/v1/customers/" + id)).andReturn());
    long version = c.get("version").asLong();
    String body = "{\"code\":\"STALE1\",\"name\":\"Primera edicion\"}";
    mvc.perform(mut(put("/api/v1/customers/" + id)).header("If-Match", "\"" + version + "\"")
        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    mvc.perform(mut(put("/api/v1/customers/" + id)).header("If-Match", "\"" + version + "\"")
        .contentType(MediaType.APPLICATION_JSON).content(body.replace("Primera", "Segunda")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
    mvc.perform(mut(put("/api/v1/customers/" + id)).header("If-Match", "abc")
        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
  }

  @Test
  void deactivateAndReactivateCustomer() throws Exception {
    long withBalance = createCustomer("BAJA1");
    money(withBalance, "topups", "{\"amountCents\":1000}");
    mvc.perform(mut(post("/api/v1/customers/" + withBalance + "/deactivate")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CUSTOMER_HAS_BALANCE"));

    long empty = createCustomer("BAJA2");
    mvc.perform(mut(post("/api/v1/customers/" + empty + "/deactivate")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
    mvc.perform(mut(post("/api/v1/customers/" + empty + "/topups"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":500}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CUSTOMER_INACTIVE"));
    mvc.perform(mut(post("/api/v1/customers/" + empty + "/reactivate")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
    assertThat(money(empty, "topups", "{\"amountCents\":500}").getResponse().getStatus()).isEqualTo(201);
    assertThat(balance(empty)).isEqualTo(500);
  }

  @Test
  void refundAndAdjustEndToEndWithAudit() throws Exception {
    long id = createCustomer("RA1");
    money(id, "topups", "{\"amountCents\":5000}");

    var refund = json(money(id, "refunds", "{\"amountCents\":1500,\"note\":\"devolucion\"}"));
    assertThat(refund.get("type").asText()).isEqualTo("REFUND");
    assertThat(refund.get("amountCents").asLong()).isEqualTo(-1500);
    assertThat(refund.get("balanceAfterCents").asLong()).isEqualTo(3500);
    assertThat(balance(id)).isEqualTo(3500);

    var up = json(money(id, "adjustments", "{\"amountCents\":200,\"note\":\"ajuste +\"}"));
    assertThat(up.get("type").asText()).isEqualTo("ADJUST");
    var down = json(money(id, "adjustments", "{\"amountCents\":-700,\"note\":\"ajuste -\"}"));
    assertThat(down.get("balanceAfterCents").asLong()).isEqualTo(3000);
    assertThat(balance(id)).isEqualTo(3000);

    assertThat(money(id, "refunds", "{\"amountCents\":100}").getResponse().getStatus()).isEqualTo(400);
    var overdrawn = json(money(id, "refunds", "{\"amountCents\":999999,\"note\":\"x\"}"));
    assertThat(overdrawn.get("balanceAfterCents").asLong()).isEqualTo(-996_999);
    assertThat(balance(id)).isEqualTo(-996_999);

    assertThat(audit("LEDGER_REFUND", refund.get("id").asLong(), "ledger_entry")).isEqualTo(1);
    assertThat(audit("LEDGER_ADJUST", up.get("id").asLong(), "ledger_entry")).isEqualTo(1);
    assertThat(audit("LEDGER_ADJUST", down.get("id").asLong(), "ledger_entry")).isEqualTo(1);
  }

  @Test
  void reverseRefundAndAdjustment() throws Exception {
    long id = createCustomer("REV1");
    money(id, "topups", "{\"amountCents\":4000}");
    var refund = json(money(id, "refunds", "{\"amountCents\":1000,\"note\":\"r\"}"));
    var adjust = json(money(id, "adjustments", "{\"amountCents\":-500,\"note\":\"a\"}"));
    assertThat(balance(id)).isEqualTo(2500);

    var r1 = mvc.perform(mut(post("/api/v1/ledger/" + adjust.get("id").asLong() + "/reversal"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"error\"}"))
        .andExpect(status().isCreated()).andReturn();
    assertThat(json(r1).get("amountCents").asLong()).isEqualTo(500);
    mvc.perform(mut(post("/api/v1/ledger/" + refund.get("id").asLong() + "/reversal"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"error\"}"))
        .andExpect(status().isCreated());
    assertThat(balance(id)).isEqualTo(4000);
    assertThat(audit("LEDGER_REVERSAL", json(r1).get("id").asLong(), "ledger_entry")).isEqualTo(1);

    mvc.perform(mut(post("/api/v1/ledger/" + adjust.get("id").asLong() + "/reversal"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"otra\"}"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_REVERSED"));
  }
}