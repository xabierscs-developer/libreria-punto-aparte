# Librería Punto Aparte — backend

API Java 21, Spring Boot 3.3 y MySQL 8.4 para clientes y saldo prepago. Es una **API pura**: no sirve ficheros estáticos ni lleva frontend embebido. La interfaz React vive en el repositorio `spa-libreriapuntoaparte` y se publica con nginx, que reenvía `/api/` a este servicio.

## API de app-hub

El contrato está en `app-hub/apps/libreria-punto-aparte/openapi.yaml`. Maven descarga la revisión fijada en `apphub.revision` dentro de `backend/pom.xml` y OpenAPI Generator genera las interfaces Spring en `backend/target/generated-sources/openapi`. Los controladores implementan esas interfaces. Las rutas y los parámetros HTTP proceden del contrato.

`backend/openapi-generator-config.json` conecta los modelos de negocio existentes con los esquemas del contrato. Las pruebas comprueban que todas las operaciones generadas están registradas en Spring y que los controladores usan sus rutas. La SPA fija la misma revisión en `api-contract.json` y genera su cliente TypeScript.

## Construcción y pruebas

`docker build -t libreria-backend .` construye solo la API (multi-etapa: `backend` compila, `test` ejecuta las pruebas, la etapa final es un JRE sin root con `mysqldump`). No hay frontend en la imagen.

Las pruebas necesitan un MySQL 8.4 con usuario `root`:

```
docker run -d --name mysql-test -e MYSQL_ROOT_PASSWORD=tmp -p 33306:3306 mysql:8.4
MYSQL_ROOT_PASSWORD=tmp TEST_MYSQL_URL=jdbc:mysql://127.0.0.1:33306/ mvn -B -f backend/pom.xml verify
docker rm -f mysql-test
```

La etapa `test` del Dockerfile hace lo mismo (`docker build --target test` y `docker run` con `TEST_MYSQL_URL` y `MYSQL_ROOT_PASSWORD`). `PerformanceAndRollbackTest` mide tiempos (50k movimientos en < 30 s) y puede fallar en equipos lentos o cargados.

## Configuración en producción

La imagen arranca con `SPRING_PROFILES_ACTIVE=prod`: escucha en `0.0.0.0:8080`, escribe logs JSON en stdout y se apaga de forma ordenada (`server.shutdown=graceful`, 30 s).

| Variable | Uso |
|---|---|
| `DB_URL`, `DB_USER` | Conexión MySQL. MySQL debe permitir crear los triggers de las migraciones. |
| `DB_PASSWORD` o `DB_PASSWORD_FILE` | Contraseña directa, o ruta a un fichero (secretos de Docker/Compose). Además se carga `configtree` desde `SECRETS_DIR` (por defecto `/run/secrets/`): un fichero `DB_PASSWORD` allí también vale. |
| `PAPELERIA_ALLOWED_HOSTS` | Hosts permitidos (cabecera `Host`), separados por comas, con puerto si no es el estándar. Debe incluir el host público (p. ej. `libreria.tailnet.ts.net`). |
| `SERVER_ADDRESS` | Interfaz de escucha (`0.0.0.0` en prod, `127.0.0.1` fuera de prod). |
| `PAPELERIA_OPERATOR_COOKIE` | Nombre de la cookie del operario (defecto `papeleria_operator`; `[A-Za-z0-9_-]{1,64}`). PRE usa otro nombre porque PRO y PRE comparten hostname y las cookies no se aíslan por puerto. |
| `JAVA_TOOL_OPTIONS` | Por defecto `-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError`. Con más de 2 CPU / 2 GB cambia a `-XX:+UseG1GC`. |

### Detrás de un proxy

El SPA se sirve con nginx, que debe reenviar `/api/` conservando estas cabeceras:

```
proxy_set_header Host              $host;           # con puerto si no es 443
proxy_set_header X-Forwarded-For   $remote_addr;
proxy_set_header X-Forwarded-Proto $scheme;         # https si lo termina Tailscale Serve/Caddy delante
```

- `server.forward-headers-strategy=native`: Tomcat solo acepta `X-Forwarded-*` de proxies internos (loopback y redes privadas). Con `X-Forwarded-Proto: https` la cookie del operario sale `Secure; HttpOnly; SameSite=Lax`; sin ella sale sin `Secure`.
- `LocalOnlyFilter` valida `Host` contra `PAPELERIA_ALLOWED_HOSTS` y, en peticiones que modifican datos, exige `Origin`/`Referer` del mismo host y `X-Requested-With: papeleria-ui`. Por eso nginx debe pasar el `Host` público tal cual.
- Si el HTTPS lo termina Tailscale Serve o Caddy delante de nginx, ese proxy también debe propagar `X-Forwarded-Proto` y `Host`.

### Actuator

Solo se exponen `health` y `prometheus`, sin detalles de componentes:

- `/actuator/health/liveness` y `/actuator/health/readiness` (readiness incluye la base de datos). El healthcheck de la imagen usa readiness.
- `/actuator/prometheus` para métricas.

Las lecturas de `/actuator/**` no se validan contra `PAPELERIA_ALLOWED_HOSTS` (así sirven a sondas y Prometheus dentro de la red interna). No son públicas porque nginx solo reenvía `/api/`: **no publiques `/actuator` fuera de la red de contenedores**. `/api/v1/health` (contrato) es el estado de negocio: reconciliación y copias.

## Operarios y datos

El primer acceso solicita el nombre del operario. El navegador lo recuerda durante un año mediante una cookie HttpOnly. «Cambiar operario» permite utilizar un puesto compartido. Los movimientos y la auditoría guardan el identificador y nombre del autor. Las tareas automáticas se registran como `system`.

Flyway aplica las migraciones de `db/mysql`. Las migraciones históricas de `db/migration` se conservan.

## Copias de seguridad

Se hacen con `mysqldump` (incluido en la imagen), se descargan como SQL y pueden guardarse automáticamente en `/backups` (volumen; rotación 7 diarias, 4 semanales, 12 mensuales). Cómo las recoge restic: `ops/docs/backups.md`.

## Despliegue

Destino: Docker en Debian mediante `app-hub`, con servicios separados para la SPA (nginx), el backend y MySQL. Sitúa `app-hub`, `libreria-punto-aparte` y `spa-libreriapuntoaparte` en carpetas hermanas y sigue las instrucciones de app-hub. Alta del servidor y Tailscale: `ops/docs/tailscale/`.
