# Gestión de movimientos y clientes

Extensión compatible del contrato app-hub fijado en pom.xml. Todas las rutas parten de `/api/v1` (o la base configurada) y usan las mismas protecciones de operario, origen y cabecera `X-Requested-With: papeleria-ui` que las operaciones existentes.

| Método | Ruta | Entrada JSON | Resultado |
| --- | --- | --- | --- |
| POST | /customers/{id}/movements | type, amountCents, note, date | LedgerEntry |
| PATCH | /ledger/{id}/type | type | LedgerEntry |
| DELETE | /ledger/{id} | — | Sin contenido |
| POST | /customers/{source}/merge/{target} | — | Sin contenido |

La creación exige `Idempotency-Key` UUID. `date` acepta fecha local de Madrid YYYY-MM-DD o instante ISO; omitida, utiliza el instante actual. Los tipos son TOPUP (ingreso), SPEND (gasto), REFUND y ADJUST. Los importes son céntimos positivos salvo ADJUST, que admite signo. REFUND y ADJUST requieren motivo. REVERSAL utiliza la operación de anulación existente.

La corrección conserva el valor absoluto para ingresos y gastos y adapta el signo. ADJUST mantiene el signo existente. Movimientos anulados y contramovimientos no admiten edición ni borrado; el servidor lo comprueba independientemente de la página mostrada.

La fusión exige clientes distintos y destino activo, conserva datos del destino, IDs, fechas, autores y vínculos de los movimientos, y elimina el origen. Las escrituras se serializan con el bloqueo global existente. Corrección, borrado y fusión recalculan saldos por fecha e ID en la misma transacción; cada acción deja registro en audit_log, que sigue siendo inmutable. La migración V5 retira los bloqueos append-only del ledger para permitir estas operaciones.

El panel añade availableBalanceCents (suma de saldos positivos) y pendingDebtCents (valor absoluto de la suma de negativos), independientes del período. Los campos anteriores permanecen para compatibilidad.

Desplegar el backend y su migración antes de la SPA. No requiere convertir tipos históricos: TOPUP y SPEND conservan sus códigos internos.
