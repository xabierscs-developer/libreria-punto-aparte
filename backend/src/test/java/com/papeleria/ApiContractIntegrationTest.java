package com.papeleria;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest
class ApiContractIntegrationTest {
  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    MySqlTestDatabase.configure(registry);
  }
  @Autowired
  @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
  RequestMappingHandlerMapping mappings;
  @Autowired Environment environment;

  @Test
  void everyAppHubOperationIsImplementedAndOwnsItsRoute() throws Exception {
    var expected = new HashSet<String>();
    var reader = new CachingMetadataReaderFactory();
    var resources = new PathMatchingResourcePatternResolver()
        .getResources("classpath*:com/papeleria/contract/api/*Api.class");
    assertThat(resources).isNotEmpty();
    for (var resource : resources) {
      var api = Class.forName(reader.getMetadataReader(resource).getClassMetadata().getClassName());
      var root = environment.resolvePlaceholders(api.getAnnotation(RequestMapping.class).value()[0]);
      for (var method : api.getDeclaredMethods()) {
        var route = method.getAnnotation(RequestMapping.class);
        if (route == null) continue;
        for (var verb : route.method()) {
          for (var path : route.value()) expected.add(verb + " " + root + path);
        }
      }
    }
    // Maintenance operations extend the pinned, backwards-compatible app-hub contract.
    String base = environment.getProperty("openapi.libreraPuntoAparte.base-path", "/api/v1");
    expected.add("PATCH " + base + "/ledger/{id}/type");
    expected.add("DELETE " + base + "/ledger/{id}");
    expected.add("DELETE " + base + "/customers/{id}");
    expected.add("POST " + base + "/customers/{source}/merge/{target}");
    expected.add("POST " + base + "/customers/{id}/movements");
    var actual = new HashSet<String>();
    mappings.getHandlerMethods().forEach((route, handler) -> {
      var controller = handler.getBeanType();
      if (!controller.getPackageName().startsWith("com.papeleria.")) return;
      if (!controller.equals(com.papeleria.ledger.MovementManagementController.class))
        assertThat(controller.getDeclaredAnnotation(RequestMapping.class)).isNull();
      assertThat(handler.getMethod().getDeclaredAnnotation(RequestMapping.class)).isNull();
      for (var verb : route.getMethodsCondition().getMethods()) {
        for (var path : route.getPatternValues()) actual.add(verb + " " + path);
      }
    });
    assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
  }
}
