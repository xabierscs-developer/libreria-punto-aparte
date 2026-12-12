# Pendiente

Estado a 12/12/2026. Este repositorio es solo el backend (API). La SPA vive en `spa-libreriapuntoaparte` y el despliegue conjunto en `app-hub`: Docker en Debian, SPA con nginx reenviando `/api/` al backend, HTTPS con Tailscale Serve. Ya no se despliega en Windows (WinSW y `jpackage` descartados).

Backend verificado con `mvn -B -f backend/pom.xml verify` contra MySQL 8.4 (39 tests, incluidos los nuevos). Ver `README.md` para ejecutarlo.

## 1. Impide el uso real en la papelería

| Pendiente | Si no se hace |
|---|---|
| **Despliegue en Debian vía app-hub** (backend, MySQL, SPA con nginx), con `PAPELERIA_ALLOWED_HOSTS` y `X-Forwarded-*` correctos. | No hay servicio en producción. |
| **Acceso de la 2.ª persona (Tailscale):** Serve HTTPS privado, ACL, aprobación de dispositivos. Falta probar desde el segundo equipo (ver `ops/docs/tailscale/`). | No está confirmado el acceso ni la identidad desde el cliente real. |
| **Activar la copia diaria** en Ajustes (carpeta `/backups`) y configurar restic en el host (`ops/docs/backups.md`). | Sin backup, un fallo de disco o un borrado supone pérdida total de saldos e historial. |
| **Restaurar una copia** al menos una vez (procedimiento en `ops/docs/backups.md`). | Un backup nunca restaurado no se sabe si funciona. |

## 2. Hecho en backend (12/12/2026)

- API pura: sin recursos estáticos ni referencias a `frontend/`; Dockerfile solo construye el backend.
- Producción: perfil `prod`, `DB_PASSWORD_FILE` y `configtree`, logs JSON a stdout, apagado ordenado, límites JVM en `JAVA_TOOL_OPTIONS`, healthcheck de readiness, actuator `health` (liveness/readiness) y `prometheus` sin detalles, `forward-headers-strategy=native`.
- Rutas inexistentes y métodos no permitidos devuelven 404 y 405 (antes 500).
- Tests nuevos: conflicto `If-Match` → 409 `STALE_VERSION`; baja con saldo (`CUSTOMER_HAS_BALANCE`), operar con cliente de baja (`CUSTOMER_INACTIVE`) y reactivación; `REFUND` y `ADJUST` por API con saldo y auditoría; anulación de ajuste y devolución (`ALREADY_REVERSED`); rotación de copias 7/4/12; actuator sin frontend, `DB_PASSWORD_FILE` y apagado graceful.

## 3. Tests que faltan

Prioridad: **A** = toca dinero o datos, **B** = seguridad o uso diario, **C** = calidad.

### A. Dinero y datos

| Test pendiente | Por qué importa |
|---|---|
| **Corte de luz o proceso muerto a mitad de una importación** y comprobar que no queda nada a medias. | Hoy solo se prueba el rollback ante un error, no ante un proceso muerto. |
| **La reconciliación detecta un descuadre real**: alterar `customer_balance` y comprobar `/api/v1/health` en `DEGRADED` y la auditoría. | Es la red de seguridad si un saldo se corrompe; nunca se ha visto saltar. |
| **Anulación sin límite de fecha** (anular un movimiento antiguo). | El libro es append-only (trigger), así que simular la fecha exige insertar con `created_at` antiguo; sin test. |
| **Restaurar una copia MySQL** (`mysqldump` → base vacía → saldos cuadran). | Depende de un ensayo real con `ops/docs/backups.md`. |
| **Copia previa a la migración** automatizada. | Se comprobó a mano una vez; no hay test. |
| **XLSX grande** (decenas de miles de filas) con memoria constante; **`.xlsm` renombrado**, **XXE** y **zip bomb**. | Medidas implementadas sin test que las demuestre. |
| **Fichero de más de 50 MB** → 413 `FILE_TOO_LARGE`. | El límite existe, no hay prueba. |
| **Importación concurrente** con cobros en mostrador. | Falta ver que el cobro espera y no falla. |
| **CSV con comillas, saltos de línea en un campo, BOM y separadores mezclados.** | Casos límite sin probar. |

### B. Seguridad y uso diario

| Test pendiente | Por qué importa |
|---|---|
| **Cabeceras de seguridad** en todas las rutas y subida multipart sin `X-Requested-With`. | Hoy solo se prueban Host y Origin. |
| **Cookie `Secure` con `X-Forwarded-Proto: https`** en un test automatizado. | Comprobado a mano contra el contenedor (12/12/2026); no hay test. |
| **Dos personas a la vez** cobrando al mismo cliente por API. | Solo hay concurrencia a nivel de servicio. |
| **Filtros y paginación**: saldo bajo, inactivos, orden, historial y auditoría. | Muchos caminos sin prueba. |

### C. Calidad

| Test pendiente | Detalle |
|---|---|
| **Auditoría de dependencias** (OWASP Dependency-Check). | No se ha ejecutado. |
| **Prueba de carga con datos reales** desde el SPA tras el despliegue. | El rendimiento se midió solo en JUnit (el test de 50k movimientos va justo contra los 30 s en equipos cargados). |
| **Impresión del ticket**, accesibilidad y navegadores. | Corresponden al repositorio de la SPA. |

## 4. Orden recomendado

1. Desplegar en Debian vía app-hub y activar la copia + restic.
2. Ensayar la restauración y el descuadre de reconciliación.
3. Probar Tailscale desde el segundo equipo.
4. Resto de tests **A**, luego **B** y **C**.
