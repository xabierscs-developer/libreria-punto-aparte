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

  JsonNode dated(long customer, String type, long cents, String date) throws Exception {
    var response = money(customer, "movements", "{\"type\":\"" + type + "\",\"amountCents\":" + cents
        + (date == null ? "" : ",\"date\":\"" + date + "\"") + "}");
    assertThat(response.getResponse().getStatus()).isEqualTo(200);
    return json(response);
  }

  @Test
  void ledgerAndExportFilterByLiteralCustomerName() throws Exception {
    long match = createCustomer("Mónica_1");
    long other = createCustomer("MonicaX1");
    dated(match, "TOPUP", 500, null);
    dated(other, "TOPUP", 200, null);

    var ledger = json(mvc.perform(get("/api/v1/ledger").param("customerName", " MONICA_ "))
        .andExpect(status().isOk()).andReturn());
    assertThat(ledger.get("total").asLong()).isEqualTo(1);
    assertThat(ledger.get("totals").get("inCents").asLong()).isEqualTo(500);
    assertThat(ledger.get("items").get(0).get("customerId").asLong()).isEqualTo(match);
    assertThat(ledger.get("items").get(0).get("customerName").asText()).isEqualTo("Cliente Mónica_1");

    var csv = mvc.perform(get("/api/v1/exports/ledger.csv").param("customerName", "MONICA_"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    assertThat(csv).contains("Cliente Mónica_1").doesNotContain("Cliente MonicaX1");
  }

  @Test
  void currentTimeAndReplayKeepChronologicalBalancesWithFutureEntries() throws Exception {
    long customer = createCustomer("DATE-NOW");
    var future = dated(customer, "TOPUP", 1000, "2099-01-02");
    UUID key = UUID.randomUUID();
    var before = java.time.Instant.now().minusSeconds(1);
    var request = post("/api/v1/customers/" + customer + "/movements");
    var created = json(mvc.perform(mut(request).header("Idempotency-Key", key.toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"SPEND\",\"amountCents\":100}"))
        .andExpect(status().isOk()).andReturn());
    assertThat(java.time.Instant.parse(created.get("createdAt").asText()))
        .isBetween(before, java.time.Instant.now().plusSeconds(1));
    assertThat(created.get("balanceAfterCents").asLong()).isEqualTo(-100);
    assertThat(jdbc.queryForObject("SELECT balance_after_cents FROM ledger_entry WHERE id=?",
        Long.class, future.get("id").asLong())).isEqualTo(900);
    var replay = json(mvc.perform(mut(post("/api/v1/customers/" + customer + "/movements"))
        .header("Idempotency-Key", key.toString()).contentType(MediaType.APPLICATION_JSON)
        .content("{\"type\":\"SPEND\",\"amountCents\":100}"))
        .andExpect(status().isOk()).andReturn());
    assertThat(replay).isEqualTo(created);
    assertThat(balance(customer)).isEqualTo(900);
  }

  @Test
  void correctingDatePreservesLocalTimeReordersBalancesFiltersAndAudits() throws Exception {
    long customer = createCustomer("DATE-EDIT");
    var first = dated(customer, "TOPUP", 1000, "2026-01-01T10:38:12.123Z");
    var second = dated(customer, "SPEND", 100, "2026-02-01T10:00:00.000Z");
    long id = first.get("id").asLong();
    var changed = json(mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
        "/api/v1/ledger/" + id + "/date")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"date\":\"2026-07-01\"}")).andExpect(status().isOk()).andReturn());
    // 11:38 Madrid in winter stays 11:38 Madrid in summer (UTC offset changes).
    assertThat(changed.get("createdAt").asText()).isEqualTo("2026-07-01T09:38:12.123Z");
    assertThat(changed.get("balanceAfterCents").asLong()).isEqualTo(900);
    assertThat(changed.get("actor")).isEqualTo(first.get("actor"));
    assertThat(changed.get("amountCents")).isEqualTo(first.get("amountCents"));
    assertThat(balance(customer)).isEqualTo(900);
    assertThat(jdbc.queryForObject("SELECT balance_after_cents FROM ledger_entry WHERE id=?",
        Long.class, second.get("id").asLong())).isEqualTo(-100);
    assertThat(jdbc.queryForObject("SELECT last_entry_at FROM customer_balance WHERE customer_id=?",
        String.class, customer)).isEqualTo(changed.get("createdAt").asText());
    assertThat(audit("LEDGER_DATE_CORRECTED", id, "ledger_entry")).isEqualTo(1);
    var ledger = json(mvc.perform(get("/api/v1/ledger").param("customerId", "" + customer))
        .andExpect(status().isOk()).andReturn());
    assertThat(ledger.get("items").get(0).get("id").asLong()).isEqualTo(id);
    mvc.perform(get("/api/v1/ledger").param("customerId", "" + customer).param("from", "2026-01-01")
        .param("to", "2026-01-31")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    mvc.perform(get("/api/v1/ledger").param("customerId", "" + customer).param("from", "2026-07-01")
        .param("to", "2026-07-01").param("type", "TOPUP").param("min", "1000")
        .param("max", "1000").param("actor", first.get("actorLogin").asText()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.totals.inCents").value(1000));
    for (String date : new String[] {"2026-02-30", "", "0000-01-01", "2026-07-01T10:00:00Z"}) {
      mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
          "/api/v1/ledger/" + id + "/date")).contentType(MediaType.APPLICATION_JSON)
          .content("{\"date\":\"" + date + "\"}")).andExpect(status().is4xxClientError());
    }
    assertThat(audit("LEDGER_DATE_CORRECTED", id, "ledger_entry")).isEqualTo(1);
    mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
        "/api/v1/ledger/" + id + "/date")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"date\":\"2026-07-01\"}")).andExpect(status().isOk());
    assertThat(audit("LEDGER_DATE_CORRECTED", id, "ledger_entry")).isEqualTo(1);
  }

  @Test
  void dateEditKeepsOffsetDuringAutumnOverlapAndResolvesSpringGap() throws Exception {
    long customer = createCustomer("DATE-DST");
    var entry = dated(customer, "TOPUP", 1000, "2026-10-25T01:30:00.000Z");
    long id = entry.get("id").asLong();
    var same = json(mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
        "/api/v1/ledger/" + id + "/date")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"date\":\"2026-10-25\"}")).andExpect(status().isOk()).andReturn());
    assertThat(same.get("createdAt")).isEqualTo(entry.get("createdAt"));
    assertThat(audit("LEDGER_DATE_CORRECTED", id, "ledger_entry")).isZero();
    var gap = json(mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
        "/api/v1/ledger/" + id + "/date")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"date\":\"2026-03-29\"}")).andExpect(status().isOk()).andReturn());
    assertThat(gap.get("createdAt").asText()).isEqualTo("2026-03-29T01:30:00.000Z");
  }

  @Test
  void cannotEditDateOfReversedMovementOrItsReversal() throws Exception {
    long customer = createCustomer("DATE-REV");
    var entry = dated(customer, "TOPUP", 1000, null);
    var reversal = json(mvc.perform(mut(post("/api/v1/ledger/" + entry.get("id").asLong() + "/reversal"))
        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
        .content("{\"reason\":\"Prueba\"}")).andExpect(status().isCreated()).andReturn());
    for (var item : new JsonNode[] {entry, reversal}) {
      mvc.perform(mut(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
          "/api/v1/ledger/" + item.get("id").asLong() + "/date")).contentType(MediaType.APPLICATION_JSON)
          .content("{\"date\":\"2026-01-01\"}"))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LINKED_REVERSAL"));
    }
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