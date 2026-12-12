package com.papeleria.importer;

import com.papeleria.contract.api.ImportsApi;
import org.springframework.http.ResponseEntity;

import com.papeleria.common.RequestContext;
import com.papeleria.export.ExportController;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class ImportController implements ImportsApi {
  public static final class ImportResponse extends java.util.LinkedHashMap<String, Object> {
    public ImportResponse(Map<String, Object> values) { super(values); }
  }
  private final jakarta.servlet.http.HttpServletResponse res;
  private final ImportService service;

  public ImportController(ImportService service, HttpServletResponse res) {
    this.res = res;
    this.service = service;
  }

  @Override
  public ResponseEntity<ImportResponse> uploadImport(String kind, MultipartFile file)
      throws IOException {
    return ResponseEntity.status(HttpStatus.CREATED).body(new ImportResponse(service.upload(kind, file, RequestContext.actor())));
  }

  @Override
  public ResponseEntity<ImportResponse> previewImport(String id) { return ResponseEntity.ok(new ImportResponse(service.preview(id))); }

  @Override
  public ResponseEntity<org.springframework.core.io.Resource> downloadImportErrors(String id) throws IOException {
    service.kindOf(id);
    res.setContentType(ExportController.CSV);
    res.setHeader("Content-Disposition", "attachment; filename=\"errores-importacion.csv\"");
    service.writeErrorsCsv(id, res.getOutputStream());
    // El cuerpo ya se ha escrito en la respuesta servlet.
    return null;
  }

  /** Ejecuta la importación con el operario de la petición. */
  @Override
  public ResponseEntity<ImportResponse> confirmImport(String id) {

    return ResponseEntity.ok(new ImportResponse(service.confirm(id, RequestContext.actor())));
  }

  @Override
  public ResponseEntity<Void> discardImport(String id) {
    service.discard(id);
    return ResponseEntity.noContent().build();
  }

  /** Plantillas: /imports/templates/customers.csv, movements.xlsx, ... (solo cabecera). */
  @Override
  public ResponseEntity<org.springframework.core.io.Resource> downloadImportTemplate(String file) throws IOException {
    int dot = file.lastIndexOf('.');
    String name = dot < 0 ? file : file.substring(0, dot);
    String fmt = dot < 0 ? "" : file.substring(dot + 1).toLowerCase();
    if (!fmt.equals("csv") && !fmt.equals("xlsx")) {
      throw com.papeleria.common.BusinessException.notFound("Plantilla");
    }
    var kind = ImportService.Kind.parse(name);
    try (var sink = ExportController.sink(fmt, "plantilla-" + name, res)) {
      sink.header(kind.columns());
      sink.finish();
    }
    // El cuerpo ya se ha escrito en la respuesta servlet.
    return null;
  }
}
