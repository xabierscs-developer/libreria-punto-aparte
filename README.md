# Librería Punto Aparte · backend

Servicio Java 21, Spring Boot y MySQL 8.4 para clientes y saldo prepago. La interfaz React vive en el repositorio `spa-libreriapuntoaparte`.

## API de app-hub

El contrato está en `app-hub/apps/libreria-punto-aparte/openapi.yaml`. Maven descarga la revisión fijada en `apphub.revision` dentro de `backend/pom.xml` y OpenAPI Generator genera las interfaces Spring en `backend/target/generated-sources/openapi`. Los controladores implementan esas interfaces. Las rutas y los parámetros HTTP proceden del contrato.

`backend/openapi-generator-config.json` conecta los modelos de negocio existentes con los esquemas del contrato. Las pruebas comprueban que todas las operaciones generadas están registradas en Spring y que los controladores usan sus rutas. La SPA fija la misma revisión en `api-contract.json` y genera su cliente TypeScript Fetch.

## Construcción y servidor

Desde la raíz, `docker build -t libreria-backend .` construye la API. El Dockerfile contiene una etapa `test` para ejecutar las pruebas contra una instancia MySQL temporal.

Configura `DB_URL`, `DB_USER` y `DB_PASSWORD` para ejecutar el jar directamente. `mvn -f backend/pom.xml package` descarga el contrato, genera las interfaces y compila el servicio. MySQL debe permitir crear los triggers de las migraciones. Compose configura esta opción.

El repositorio app-hub contiene el despliegue conjunto con servicios separados para la SPA, el backend y MySQL. Sitúa `app-hub`, `libreria-punto-aparte` y `spa-libreriapuntoaparte` en carpetas hermanas y sigue las instrucciones de app-hub. Nginx en la SPA reenvía `/api/` al backend y conserva las cookies y las descargas.

## Operarios y datos

El primer acceso solicita el nombre del operario. El navegador lo recuerda durante un año mediante una cookie HttpOnly. «Cambiar operario» permite utilizar un puesto compartido. Los movimientos y la auditoría guardan el identificador y nombre del autor. Las tareas automáticas se registran como `system`.

Flyway aplica las migraciones de `db/mysql` sobre MySQL. El historial conserva sus autores anteriores. Las bases SQLite requieren una importación de datos antes del cambio a producción. Las migraciones históricas se conservan en `db/migration`.

Las copias de seguridad utilizan `mysqldump`, incluido en la imagen. Se descargan como SQL y pueden guardarse automáticamente en `/backups`.
