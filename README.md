# Librería Punto Aparte

Gestión de clientes y saldo prepago con Java 21, Spring Boot, React y MySQL 8.4.

## Servidor Debian

El repositorio app-hub contiene el contrato OpenAPI y Docker Compose para PRE y PRO. Coloca ambos repositorios en carpetas hermanas y sigue las instrucciones de app-hub. El Dockerfile construye el frontend dentro del jar y ejecuta la aplicación con un usuario sin privilegios.

## Desarrollo

Configura DB_URL (jdbc:mysql://127.0.0.1:3306/papeleria?connectionTimeZone=UTC), DB_USER y DB_PASSWORD para una base MySQL vacía. El usuario necesita permisos sobre esa base para las migraciones, vistas y triggers. Con binary logging activo, MySQL debe permitir crear triggers mediante log_bin_trust_function_creators=1, como hace Compose. Flyway crea el esquema al arrancar.

Construye el frontend con npm ci y npm run build desde frontend. Ejecuta mvn package desde backend. Inicia el jar con Java 21. El modo local escucha en 127.0.0.1:8080. Para las copias SQL también se necesita mysqldump, incluido en la imagen Docker.

## Pruebas

Docker permite ejecutar las pruebas contra MySQL real. Construye la etapa test con docker build --target test -t libreria-test . y ejecútala en una red que pueda alcanzar un MySQL de pruebas. Configura TEST_MYSQL_URL (URL JDBC del servidor terminada en /) y MYSQL_ROOT_PASSWORD. Cada clase de integración crea una base independiente con prefijo papeleria_test_. Usa una instancia MySQL temporal dedicada.

## Datos existentes

La base SQLite anterior necesita una importación de datos a MySQL. Conserva el fichero original y verifica clientes, movimientos, saldos y ajustes antes de pasar a PRO. Las migraciones históricas SQLite se conservan en db/migration. El servidor utiliza db/mysql.

## Operarios

En el primer acceso, introduce el nombre del operario. El navegador lo recuerda durante un año mediante una cookie HttpOnly. En un puesto compartido, utiliza «Cambiar operario» antes de continuar con otra persona. Los nombres se guardan en `users`. Los movimientos y la auditoría conservan el identificador y el nombre de quien realizó la operación. Las tareas automáticas se registran como `system`.

La identificación se realiza mediante el nombre declarado. La migración V2 crea la tabla y retira la configuración anterior del PIN. El historial existente conserva los autores que ya tenía registrados.

Los lanzadores y los scripts de Windows se han retirado. El arranque y la construcción se realizan con Docker Compose y el Dockerfile.
