package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class FeaturesIntegrationTest {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    MySqlTestDatabase.configure(r);
    r.add("app.allowed-hosts", () -> "localhost");
  }

  static final ObjectMapper OM = new ObjectMapper();
  static final Charset WIN = Charset.forName("windows-1252");

  @Autowired WebApplicationContext ctx;
  MockMvc mvc;

  @BeforeEach
  void setUp() throws Exception {
    mvc = MockMvcBuilders.webAppContextSetup(ctx)
        .defaultRequest(get("/").header("Host", "localhost").cookie(new jakarta.servlet.http.Cookie(
            com.papeleria.operator.OperatorService.COOKIE, ctx.getBean(com.papeleria.operator.OperatorService.class).identify("Operario pruebas").id())))
        .addFilters(ctx.getBean(com.papeleria.common.LocalOnlyFilter.class),
            ctx.getBean(com.papeleria.common.ActorFilter.class))
        .build();

  }

  static <B extends org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<B>> B mut(B b) {
    return b.header("X-Requested-With", "papeleria-ui");
  }

  JsonNode json(MvcResult r) throws Exception {
    return OM.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  long createCustomer(String code, String name) throws Exception {
    return json(mvc.perform(mut(post("/api/v1/customers")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"code\":\"" + code + "\",\"name\":\"" + name + "\"}"))
        .andExpect(status().isCreated()).andReturn()).get("id").asLong();
  }

  MvcResult upload(String kind, String filename, byte[] bytes) throws Exception {
    return mvc.perform(mut(multipart("/api/v1/imports")
        .file(new MockMultipartFile("file", filename, "application/octet-stream", bytes))
        .param("kind", kind))).andReturn();
  }

  JsonNode customerByCode(String code) throws Exception {
    var page = json(mvc.perform(get("/api/v1/customers").param("q", code)).andReturn());
    for (var c : page.get("items")) if (c.get("code").asText().equals(code)) return c;
    return null;
  }

  @Test
  void createWithoutCodeAssignsOneViaApi() throws Exception {
    var created = json(mvc.perform(mut(post("/api/v1/customers")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"name\":\"Sin código API\"}")).andExpect(status().isCreated()).andReturn());
    assertThat(created.get("code").asText()).matches("C\\d{3,}");
    // sin nombre sigue siendo un error de validación
    mvc.perform(mut(post("/api/v1/customers")).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void balanceIsNeverServedFromHttpCache() throws Exception {
    long id = createCustomer("CACHE1", "Cache Uno");
    var first = mvc.perform(get("/api/v1/customers/" + id)).andExpect(status().isOk()).andReturn();
    assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
    assertThat(first.getResponse().getHeader("ETag")).isNull();

    mvc.perform(mut(post("/api/v1/customers/" + id + "/topups")).header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":2000}")).andExpect(status().isCreated());

    // un navegador que revalida con la versión antigua debe recibir 200 con el saldo nuevo, nunca 304
    mvc.perform(get("/api/v1/customers/" + id).header("If-None-Match", "\"0\""))
        .andExpect(status().isOk()).andExpect(jsonPath("$.balanceCents").value(2000));
  }

  @Test
  void searchUsesFtsAndPrefix() throws Exception {
    createCustomer("S1", "María Gómez");
    createCustomer("S2", "Pedro Ruiz");
    assertThat(json(mvc.perform(get("/api/v1/customers").param("q", "gom")).andReturn()).get("total").asInt())
        .isEqualTo(1);
    assertThat(json(mvc.perform(get("/api/v1/customers").param("q", "MARÍA")).andReturn()).get("total").asInt())
        .isEqualTo(1);
    assertThat(json(mvc.perform(get("/api/v1/customers").param("q", "ru")).andReturn()).get("total").asInt())
        .isEqualTo(1);
    assertThat(json(mvc.perform(get("/api/v1/customers").param("q", "zzzz")).andReturn()).get("total").asInt())
        .isZero();
    assertThat(json(mvc.perform(get("/api/v1/customers/suggest").param("q", "pedro")).andReturn()).size())
        .isEqualTo(1);
    // comillas en la búsqueda no rompen la consulta FTS
    mvc.perform(get("/api/v1/customers").param("q", "a\"b")).andExpect(status().isOk());
  }

  @Test
  void importCustomersWindows1252ThenRejectSameFile() throws Exception {
    String csv = "code;name;phone;document;notes;initial_balance\r\n"
        + "I1;José Núñez;600123456;X1234567;nota;12,50\r\n"
        + "I2;Ana;;;;\r\n";
    var created = upload("CUSTOMERS", "clientes.csv", csv.getBytes(WIN));
    assertThat(created.getResponse().getStatus()).isEqualTo(201);
    var job = json(created);
    assertThat(job.get("errorRows").asInt()).isZero();
    assertThat(job.get("okRows").asInt()).isEqualTo(2);
    assertThat(job.get("sample").get(0).get("values").get("name").asText()).isEqualTo("José Núñez");

    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXECUTED"));
    var c = customerByCode("I1");
    assertThat(c.get("name").asText()).isEqualTo("José Núñez");
    assertThat(c.get("balanceCents").asLong()).isEqualTo(1250);
    assertThat(customerByCode("I2").get("balanceCents").asLong()).isZero();

    var again = upload("CUSTOMERS", "clientes.csv", csv.getBytes(WIN));
    assertThat(again.getResponse().getStatus()).isEqualTo(409);
    assertThat(json(again).get("code").asText()).isEqualTo("FILE_ALREADY_IMPORTED");
  }

  @Test
  void importCustomersAllowsNegativeInitialBalance() throws Exception {
    String csv = "code;name;initial_balance\nNEG1;Cliente con deuda;-7,50\n";
    var job = json(upload("CUSTOMERS", "clientes-negativo.csv", csv.getBytes(StandardCharsets.UTF_8)));
    assertThat(job.get("errorRows").asInt()).isZero();
    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXECUTED"));
    assertThat(customerByCode("NEG1").get("balanceCents").asLong()).isEqualTo(-750);
  }

  @Test
  void importSignedAmountsAndLocalizedNegativeCustomerBalances() throws Exception {
    String clients = "code;name;saldo\nSIGNED;Saldo negativo;−75,00\nPLUS;Saldo positivo;+10.50\nZERO;Saldo cero;0\n";
    var clientJob = json(upload("CUSTOMERS", "signed-customers.csv", clients.getBytes(StandardCharsets.UTF_8)));
    assertThat(clientJob.get("errorRows").asInt()).isZero();
    mvc.perform(mut(post("/api/v1/imports/" + clientJob.get("id").asText() + "/confirm"))).andExpect(status().isOk());
    assertThat(customerByCode("SIGNED").get("balanceCents").asLong()).isEqualTo(-7500);
    assertThat(customerByCode("PLUS").get("balanceCents").asLong()).isEqualTo(1050);
    assertThat(customerByCode("ZERO").get("balanceCents").asLong()).isZero();
    String moves = "row_id;customer_code;type;amount;note\nsgn1;SIGNED;INGRESO;-7,50;correccion\nsgn2;SIGNED;GASTO;−2.50;gasto\nsgn3;SIGNED;INGRESO;+20,00;ingreso\nsgn4;SIGNED;INGRESO;0;sin efecto\n";
    var job = json(upload("MOVEMENTS", "signed-movements.csv", moves.getBytes(StandardCharsets.UTF_8)));
    assertThat(job.get("errorRows").asInt()).isZero();
    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm"))).andExpect(status().isOk());
    assertThat(customerByCode("SIGNED").get("balanceCents").asLong()).isEqualTo(-6500);
  }

  @Test
  void importXlsxNegativeBalancesWithCurrencyAndGrouping() throws Exception {
    byte[] bytes;
    try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("Clientes");
      var header = sheet.createRow(0);
      header.createCell(0).setCellValue("code"); header.createCell(1).setCellValue("name"); header.createCell(2).setCellValue("saldo");
      var row = sheet.createRow(1);
      row.createCell(0).setCellValue("XLSNEG"); row.createCell(1).setCellValue("Deuda Excel");
      var amount = row.createCell(2); amount.setCellValue(-1234.56);
      var style = workbook.createCellStyle(); style.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00 €")); amount.setCellStyle(style);
      workbook.write(out); bytes = out.toByteArray();
    }
    var job = json(upload("CUSTOMERS", "negative.xlsx", bytes));
    assertThat(job.get("errorRows").asInt()).isZero();
    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm"))).andExpect(status().isOk());
    assertThat(customerByCode("XLSNEG").get("balanceCents").asLong()).isEqualTo(-123456);
  }

  @Test
  void importWithErrorsCannotBeConfirmed() throws Exception {
    String csv = "code,name,initial_balance\nE1,Uno,1.234\nE1,Dos,5\n,Sin código,\n";
    var res = upload("CUSTOMERS", "malo.csv", csv.getBytes(StandardCharsets.UTF_8));
    var job = json(res);
    assertThat(job.get("errorRows").asInt()).isEqualTo(3);

    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm")))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("IMPORT_HAS_ERRORS"));

    var csvErr = mvc.perform(get("/api/v1/imports/" + job.get("id").asText() + "/errors.csv"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    assertThat(csvErr).startsWith("\uFEFFfila;columna;mensaje").contains("initial_balance").contains("duplicado");
    assertThat(customerByCode("E1")).isNull();
  }

  @Test
  void importMovementDates(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbc) throws Exception {
    createCustomer("MVD", "Mov Fecha");
    String invalid = "customer_code,type,amount,date\nMVD,TOPUP,1,29/02/2023\nMVD,TOPUP,1,1/2/2024\n";
    var bad = json(upload("MOVEMENTS", "invalid.csv", invalid.getBytes(StandardCharsets.UTF_8)));
    assertThat(bad.get("errorRows").asInt()).isEqualTo(2);
    assertThat(bad.at("/errors/0/errors/0/column").asText()).isEqualTo("date");

    String valid = "customer_code,type,amount,fecha\nMVD,TOPUP,5,29/02/2024\nMVD,SPEND,1,01/07/2024\nMVD,TOPUP,1,\n";
    var job = json(upload("MOVEMENTS", "dates.csv", valid.getBytes(StandardCharsets.UTF_8)));
    String id = job.get("id").asText();
    mvc.perform(mut(post("/api/v1/imports/" + id + "/confirm"))).andExpect(status().isOk());
    var dates = jdbc.queryForList("SELECT created_at FROM ledger_entry WHERE import_job_id=? ORDER BY id", String.class, id);
    assertThat(dates).hasSize(3).startsWith("2024-02-28T23:00:00.000Z", "2024-06-30T22:00:00.000Z");
    assertThat(dates.get(2)).isNotBlank();
  }

  @Test
  void importMovementsAllowsNegativeBalance() throws Exception {
    createCustomer("MV1", "Mov Uno");
    String csv = "row_id,customer_code,type,amount,note\nneg-1,MV1,TOPUP,5.00,x\nneg-2,MV1,SPEND,9.00,y\n";
    var job = json(upload("MOVEMENTS", "mov-neg.csv", csv.getBytes(StandardCharsets.UTF_8)));
    assertThat(job.get("errorRows").asInt()).isZero();
    String id = job.get("id").asText();
    mvc.perform(mut(post("/api/v1/imports/" + id + "/confirm"))).andExpect(status().isOk());
    assertThat(customerByCode("MV1").get("balanceCents").asLong()).isEqualTo(-400);

    // misma row_id en otro fichero distinto: se detecta como ya importada
    String dup = """
        row_id,customer_code,type,amount,note
        neg-1,MV1,TOPUP,10.00,otra vez
        neg-1,MV1,TOPUP,10.00,repetida
        neg-3,MV1,TOPUP,10.00,nueva
        """;
    var dupJob = json(upload("MOVEMENTS", "mov-dup.csv", dup.getBytes(StandardCharsets.UTF_8)));
    assertThat(dupJob.get("errorRows").asInt()).isEqualTo(2);
    assertThat(dupJob.at("/errors/0/errors/0/message").asText()).isEqualTo("ya fue importado anteriormente");
    assertThat(dupJob.at("/errors/1/errors/0/message").asText()).isEqualTo("row_id repetido en el fichero");
  }

  @Test
  void importHistoricalMovementsPreservesTheCurrentBalance(
      @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc) throws Exception {
    String customers = "code,name,initial_balance\nHIST1,Cliente con saldo,0.54\n";
    var customerJob = json(upload("CUSTOMERS", "saldo-actual.csv", customers.getBytes(StandardCharsets.UTF_8)));
    mvc.perform(mut(post("/api/v1/imports/" + customerJob.get("id").asText() + "/confirm")))
        .andExpect(status().isOk());
    long customerId = customerByCode("HIST1").get("id").asLong();

    var out = new ByteArrayOutputStream();
    try (var wb = new XSSFWorkbook()) {
      var sheet = wb.createSheet();
      String[][] cells = {
          {"row_id", "customer_code", "type", "amount", "date"},
          {"hist-1", "HIST1", "SPEND", "7.00", "01/06/2024"},
          {"hist-2", "HIST1", "TOPUP", "2.00", "02/06/2024"}
      };
      for (int i = 0; i < cells.length; i++) {
        var row = sheet.createRow(i);
        for (int j = 0; j < cells[i].length; j++) row.createCell(j).setCellValue(cells[i][j]);
      }
      wb.write(out);
    }

    byte[] excel = out.toByteArray();
    var job = json(mvc.perform(mut(multipart("/api/v1/imports")
        .file(new MockMultipartFile("file", "historial.xlsx", "application/octet-stream", excel))
        .param("kind", "MOVEMENT_HISTORY")))
        .andExpect(status().isCreated()).andReturn());
    assertThat(job.get("errorRows").asInt()).isZero();
    assertThat(job.get("preserveBalance").asBoolean()).isTrue();
    assertThat(customerByCode("HIST1").get("balanceCents").asLong()).isEqualTo(54);

    mvc.perform(mut(post("/api/v1/customers/" + customerId + "/topups"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":100}"))
        .andExpect(status().isCreated());

    String jobId = job.get("id").asText();
    mvc.perform(mut(post("/api/v1/imports/" + jobId + "/confirm")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.preserveBalance").value(true));
    assertThat(customerByCode("HIST1").get("balanceCents").asLong()).isEqualTo(154);
    assertThat(jdbc.queryForList("SELECT type FROM ledger_entry WHERE import_job_id=? ORDER BY id", String.class, jobId))
        .containsExactly("ADJUST", "SPEND", "TOPUP");
    assertThat(jdbc.queryForList("SELECT amount_cents FROM ledger_entry WHERE import_job_id=? ORDER BY id", Long.class, jobId))
        .containsExactly(500L, -700L, 200L);
    assertThat(jdbc.queryForList("SELECT balance_after_cents FROM ledger_entry WHERE import_job_id=? ORDER BY id", Long.class, jobId))
        .containsExactly(654L, -46L, 154L);

    var repeat = upload("MOVEMENTS", "mismo-historial.xlsx", excel);
    assertThat(repeat.getResponse().getStatus()).isEqualTo(409);
    assertThat(json(repeat).get("code").asText()).isEqualTo("FILE_ALREADY_IMPORTED");
  }

  @Test
  void importMovementsFlagsBalanceOutsideRangeInPreview() throws Exception {
    createCustomer("MVR1", "Mov Fuera de rango");
    String csv = """
        customer_code,type,amount
        MVR1,SPEND,92233720368547758.07
        MVR1,SPEND,0.02
        """;
    var job = json(upload("MOVEMENTS", "mov-fuera-de-rango.csv", csv.getBytes(StandardCharsets.UTF_8)));
    assertThat(job.get("errorRows").asInt()).isEqualTo(1);
    assertThat(job.at("/errors/0/row").asInt()).isEqualTo(3);
    assertThat(job.at("/errors/0/errors/0/column").asText()).isEqualTo("amount");
    assertThat(job.at("/errors/0/errors/0/message").asText()).contains("fuera del rango");
    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm")))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("IMPORT_HAS_ERRORS"));
    assertThat(customerByCode("MVR1").get("balanceCents").asLong()).isZero();
  }

  @Test
  void importMovementsRejectsBalanceOutsideRangeAfterPreview(
      @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc) throws Exception {
    long customerId = createCustomer("MVR2", "Mov Saldo actualizado");
    String csv = """
        customer_code,type,amount
        MVR2,SPEND,0.01
        MVR2,SPEND,92233720368547758.07
        """;
    var job = json(upload("MOVEMENTS", "mov-saldo-actualizado.csv", csv.getBytes(StandardCharsets.UTF_8)));
    assertThat(job.get("errorRows").asInt()).isZero();
    String jobId = job.get("id").asText();

    mvc.perform(mut(post("/api/v1/customers/" + customerId + "/spends"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":1}"))
        .andExpect(status().isCreated());

    mvc.perform(mut(post("/api/v1/imports/" + jobId + "/confirm")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BALANCE_OUT_OF_RANGE"));
    assertThat(customerByCode("MVR2").get("balanceCents").asLong()).isEqualTo(-1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entry WHERE import_job_id = ?",
        Integer.class, jobId)).isZero();
  }

  @Test
  void importXlsx() throws Exception {
    var out = new ByteArrayOutputStream();
    try (var wb = new XSSFWorkbook()) {
      var sh = wb.createSheet();
      var h = sh.createRow(0);
      h.createCell(0).setCellValue("Código");
      h.createCell(1).setCellValue("Nombre");
      h.createCell(2).setCellValue("Saldo inicial");
      var r = sh.createRow(1);
      r.createCell(0).setCellValue("X1");
      r.createCell(1).setCellValue("Laura Díaz");
      r.createCell(2).setCellValue(7.5);
      wb.write(out);
    }
    var job = json(upload("CUSTOMERS", "clientes.xlsx", out.toByteArray()));
    assertThat(job.get("errorRows").asInt()).isZero();
    mvc.perform(mut(post("/api/v1/imports/" + job.get("id").asText() + "/confirm"))).andExpect(status().isOk());
    assertThat(customerByCode("X1").get("balanceCents").asLong()).isEqualTo(750);
  }

  @Test
  void rejectsFakeXlsxAndDiscard() throws Exception {
    assertThat(upload("CUSTOMERS", "falso.xlsx", "code;name\nA;B\n".getBytes()).getResponse().getStatus())
        .isEqualTo(400);
    var job = json(upload("CUSTOMERS", "descartar.csv", "code;name\nD1;Desc\n".getBytes()));
    mvc.perform(mut(delete("/api/v1/imports/" + job.get("id").asText()))).andExpect(status().isNoContent());
    mvc.perform(get("/api/v1/imports/" + job.get("id").asText())).andExpect(jsonPath("$.status").value("DISCARDED"));
    assertThat(customerByCode("D1")).isNull();
  }

  @Test
  void templatesAndExports() throws Exception {
    var tpl = mvc.perform(get("/api/v1/imports/templates/customers.csv")).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    assertThat(tpl).startsWith("\uFEFFcode;name;phone;document;notes;initial_balance");

    long id = createCustomer("EX1", "=cmd Export");
    mvc.perform(mut(post("/api/v1/customers/" + id + "/topups")).header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":1250}")).andExpect(status().isCreated());

    var csv = mvc.perform(get("/api/v1/exports/customers.csv")).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    assertThat(csv).startsWith("\uFEFFCódigo;Nombre").contains("EX1;'=cmd Export").contains("12,50");

    var ledger = mvc.perform(get("/api/v1/exports/ledger.csv").param("customerId", String.valueOf(id))
        .param("from", "2020-01-01").param("to", "2100-01-01")).andReturn().getResponse()
        .getContentAsString(StandardCharsets.UTF_8);
    assertThat(ledger).contains("TOPUP").contains("12,50");

    var xlsx = mvc.perform(get("/api/v1/exports/ledger.xlsx")).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsByteArray();
    assertThat(xlsx[0]).isEqualTo((byte) 'P');
    mvc.perform(get("/api/v1/exports/audit.csv")).andExpect(status().isOk());
    mvc.perform(get("/api/v1/exports/nada.csv")).andExpect(status().isNotFound());
  }

  @Test
  void dashboardReceiptAndAudit() throws Exception {
    long id = createCustomer("DB1", "Dash Uno");
    var key = UUID.randomUUID().toString();
    var topup = json(mvc.perform(mut(post("/api/v1/customers/" + id + "/topups")).header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":2000}")).andReturn());
    mvc.perform(mut(post("/api/v1/customers/" + id + "/spends")).header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{\"amountCents\":500}")).andExpect(status().isCreated());

    var d = json(mvc.perform(get("/api/v1/dashboard/summary")).andExpect(status().isOk()).andReturn());
    assertThat(d.get("totalBalanceCents").asLong()).isGreaterThanOrEqualTo(1500);
    assertThat(d.get("series").size()).isGreaterThanOrEqualTo(1);
    assertThat(d.get("totals").get("spendsCents").asLong()).isGreaterThanOrEqualTo(500);
    assertThat(d.get("averageTicketCents").asLong()).isGreaterThan(0);
    assertThat(d.get("topCustomersByBalance").size()).isGreaterThanOrEqualTo(1);

    mvc.perform(get("/api/v1/ledger/" + topup.get("id").asLong() + "/receipt")).andExpect(status().isOk())
        .andExpect(jsonPath("$.customer.code").value("DB1")).andExpect(jsonPath("$.businessName").exists());

    mvc.perform(get("/api/v1/audit").param("entity", "customer").param("id", String.valueOf(id)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].action").value("CUSTOMER_CREATED"));
    mvc.perform(get("/api/v1/dashboard/summary").param("from", "no-fecha")).andExpect(status().isBadRequest());
  }

  @Test
  void settingsValidate() throws Exception {
    mvc.perform(mut(put("/api/v1/settings")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"low_balance_cents\":\"abc\"}")).andExpect(status().isBadRequest());
    mvc.perform(mut(put("/api/v1/settings")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"unknown_setting\":\"x\"}")).andExpect(status().isBadRequest());
    mvc.perform(mut(put("/api/v1/settings")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"backup_enabled\":\"true\",\"backup_dir\":\"\"}")).andExpect(status().isBadRequest());
    mvc.perform(mut(put("/api/v1/settings")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"low_balance_cents\":\"900\",\"business_name\":\"Mi Papelería\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.low_balance_cents").value("900"));
    var s = json(mvc.perform(get("/api/v1/settings")).andReturn());
    assertThat(s.has("unknown_setting")).isFalse();
  }

  @Test
  void backupDownloadAndConfiguredBackupWithRotation() throws Exception {
    var bytes = mvc.perform(mut(post("/api/v1/backup/download"))).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsByteArray();
    assertThat(new String(bytes, StandardCharsets.UTF_8)).contains("CREATE TABLE", "customer", "ledger_entry");

    Path dir = Files.createTempDirectory("papeleria-bk");
    mvc.perform(mut(put("/api/v1/settings")).contentType(MediaType.APPLICATION_JSON)
        .content("{\"backup_enabled\":\"true\",\"backup_dir\":\"" + dir.toString().replace("\\", "\\\\") + "\"}"))
        .andExpect(status().isOk());
    mvc.perform(mut(post("/api/v1/backup/run"))).andExpect(status().isOk());
    try (var files = Files.list(dir)) {
      assertThat(files.filter(p -> p.toString().endsWith(".sql")).count()).isEqualTo(1);
    }
    mvc.perform(get("/api/v1/health")).andExpect(jsonPath("$.backup.configured").value(true));
  }
}
