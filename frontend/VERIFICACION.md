# Verificación del frontend

Verificación del despliegue MySQL y del flujo de operarios.

## Comprobaciones

- `npm test` comprueba importes, doble clic, idempotencia, reintentos y devoluciones.
- `npm run build` comprueba TypeScript y construye el frontend dentro del backend.
- Los E2E ejecutan ocho flujos en escritorio, tablet y móvil. Cubren primer acceso, persistencia y cambio de operario, caja, anulación, tickets, auditoría, exportaciones, importación, ajustes, copias SQL, teclado, enlaces profundos y edición de clientes.
- Las pruebas del backend comprueban la atribución por operario, los saldos concurrentes, las importaciones y la migración V1 a V2 conservando autores y saldos.

Para probar un despliegue Docker existente, configura `E2E_BASE_URL` con su URL y ejecuta `npm run test:e2e`. Con `PW_CHANNEL=msedge` se utiliza el Edge instalado. Para arrancar el jar desde Playwright, configura `DB_URL`, `DB_USER` y `DB_PASSWORD` sobre una base MySQL dedicada a pruebas.

## Defectos que encontró esta verificación y se corrigieron

| Defecto | Causa | Corrección |
|---|---|---|
| **El saldo mostrado no se actualizaba tras una recarga** (backend) | `GET /customers/{id}` enviaba `ETag` con la versión del cliente, que no cambia al mover saldo. El navegador revalidaba, Spring contestaba 304 y se reutilizaba el cuerpo antiguo. | Se elimina el `ETag` y se añade `Cache-Control: no-store` a toda `/api/**`. Test de regresión en el backend. |
| Desbordamiento horizontal a 768 px con datos | El `<span class="sr-only">` (absolute) de la cabecera de acciones no quedaba contenido por `.table-wrap`. | `.table-wrap { position: relative }`. Además, `grid-template-columns: minmax(0,1fr)` en `.stack`/`.stack-lg`. |
| El menú móvil no devolvía el foco con Escape | Se enfocaba el botón mientras el contenedor seguía `inert`. | `inert = false` de forma síncrona antes de enfocar. |
| El buscador de la caja perdía el foco al entrar | `Layout` enfocaba `<main>` después del `autoFocus` de la vista. | Solo se enfoca `<main>` si el foco no está ya dentro. |
| La vista previa de importación desaparecía en tablet | El `onSuccess` de "Descartar" se ejecutaba después de una subida nueva y limpiaba el trabajo activo. | Solo limpia el trabajo descartado y el fichero seleccionado al comenzar el descarte. Una selección posterior se conserva. |
| `/clientes/999999` y ticket inexistente sin `<h1>` | Vistas de error sin encabezado principal. | Añadido. |
| `1,234` se leía como 1234 € | La coma se trataba como separador de miles. | Coma como único separador = decimal; más de 2 decimales es inválido. |

## Cosas que no se han comprobado o tienen límites

- **Navegador:** `npx playwright install chromium` falla en este equipo (`self-signed certificate in certificate chain`, proxy TLS corporativo). El E2E se ejecutó con el **Microsoft Edge instalado** (`PW_CHANNEL=msedge`). No se ha probado en Firefox ni Safari.
- **Revisión visual:** se generan capturas en `test-results/`, pero **no se han revisado visualmente**. No se afirma ninguna valoración estética; solo comprobaciones automáticas de desbordamiento, foco y funcionamiento.
- **Accesibilidad:** hay comprobaciones manuales de teclado y foco automatizadas, pero no se ha pasado una herramienta como axe ni se ha probado con un lector de pantalla.
- **Tailscale / segunda persona:** el 23/11/2026 se configuraron Serve HTTPS privado, Host permitido, ACL solo miembros → servidor:443 y aprobación de nuevos dispositivos. Se comprobó desde el servidor que Caja carga por HTTPS y `/api/v1/me` identifica la cuenta. Sigue pendiente la prueba desde el segundo equipo; ver `../ops/docs/tailscale/setup.md`.
- **Impresión del ticket:** existe `@media print` para 72 mm, pero no se ha impreso en una impresora real.
- **Dependencias:** `recharts` 2.x marcado como obsoleto por npm (la 3.x es la activa); sin migrar.
