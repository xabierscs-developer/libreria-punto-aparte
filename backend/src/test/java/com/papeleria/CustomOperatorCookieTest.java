package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.papeleria.operator.OperatorService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class CustomOperatorCookieTest {
  private static final String NAME = "papeleria_operator_pre";

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    MySqlTestDatabase.configure(registry);
    registry.add("papeleria.operator-cookie", () -> NAME);
    registry.add("app.allowed-hosts", () -> "localhost");
  }

  @Autowired WebApplicationContext context;
  private final ObjectMapper json = new ObjectMapper();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context)
        .defaultRequest(get("/").header("Host", "localhost"))
        .addFilters(context.getBean(com.papeleria.common.LocalOnlyFilter.class),
            context.getBean(com.papeleria.common.ActorFilter.class)).build();
  }

  @Test
  void cookieUsesConfiguredNameAndDefaultNameDoesNotAuthenticate() throws Exception {
    var response = mvc.perform(post("/api/v1/operators").header("X-Requested-With", "papeleria-ui")
            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Operario pre\"}"))
        .andExpect(status().isOk()).andReturn().getResponse();
    assertThat(response.getHeader("Set-Cookie")).startsWith(NAME + "=");
    String id = json.readTree(response.getContentAsString()).get("id").asText();

    mvc.perform(get("/api/v1/me").cookie(new Cookie(NAME, id))).andExpect(jsonPath("$.operatorRequired").value(false));
    mvc.perform(get("/api/v1/me").cookie(new Cookie(OperatorService.COOKIE, id)))
        .andExpect(jsonPath("$.operatorRequired").value(true));
  }
}
