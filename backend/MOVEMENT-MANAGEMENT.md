# Gestión de movimientos y clientes

Operaciones definidas en el contrato OpenAPI de app-hub fijado en pom.xml; las rutas y firmas se generan desde ese contrato. Todas las rutas parten de `/api/v1` (o la base configurada) y usan las mismas protecciones de operario, origen y cabecera `X-Requested-With: papeleria-ui` que las operaciones existentes.

| Método | Ruta | Entrada JSON | Resultado |
| --- | --- | --- | --- |
| POST | /customers/{id}/movements | type, amountCents, note, date | LedgerEntry |
| PATCH | /ledger/{id}/type | type | LedgerEntry |
| PATCH | /ledger/{id}/date | date (YYYY-MM-DD) | LedgerEntry |
| DELETE | /ledger/{id} | — | Sin contenido |
| DELETE | /customers/{id} | — | Sin contenido |
| POST | /customers/{source}/merge/{target} | — | Sin contenido |

La creación exige `Idempotency-Key` UUID. `date` acepta fecha local de Madrid YYYY-MM-DD o instante ISO; omitida, utiliza el instante actual. Los tipos son TOPUP (ingreso), SPEND (gasto), REFUND y ADJUST. Los importes son céntimos positivos salvo ADJUST, que admite signo. REFUND y ADJUST requieren motivo. REVERSAL utiliza la operación de anulación existente.

La corrección conserva el valor absoluto para ingresos y gastos y adapta el signo. ADJUST mantiene el signo existente. Movimientos anulados y contramovimientos no admiten edición ni borrado; el servidor lo comprueba independientemente de la página mostrada.

La fusión exige clientes distintos y destino activo, conserva datos del destino, IDs, fechas, autores y vínculos de los movimientos, y elimina el origen. Las escrituras se serializan con el bloqueo global existente. Corrección, borrado y fusión recalculan saldos por fecha e ID en la misma transacción; cada acción deja registro en audit_log, que sigue siendo inmutable. La migración V5 retira los bloqueos append-only del ledger para permitir estas operaciones.

El panel añade availableBalanceCents (suma de saldos positivos) y pendingDebtCents (valor absoluto de la suma de negativos), independientes del período. Los campos anteriores permanecen para compatibilidad.

Desplegar el backend y su migración antes de la SPA. No requiere convertir tipos históricos: TOPUP y SPEND conservan sus códigos internos.

El borrado independiente elimina cliente, saldo y todos sus movimientos (anulaciones primero para respetar sus vínculos). Conserva una instantánea del cliente, saldo y movimientos en CUSTOMER_DELETED dentro de la auditoría inmutable. La SPA exige confirmación mostrando nombre, saldo y número de movimientos.

Importaciones: saldo inicial positivo, cero o negativo; movimientos con importes positivos o negativos. Un importe negativo se normaliza a SPEND con su magnitud absoluta para evitar una doble negación. INGRESO/INGRESOS y GASTO/GASTOS son alias de TOPUP y SPEND. Se admiten coma o punto decimal, signo +/−, moneda €, formato contable entre paréntesis y miles con ambos separadores cuando el formato sea inequívoco. Se mantienen los céntimos exactos y el rechazo de formatos ambiguos o fuera de rango. Las filas con importe cero se aceptan y conservan en el job, sin generar asientos sin efecto.

La edición de fecha conserva la hora local de Madrid y recalcula todo el historial, incluido el último movimiento. Registra valores anteriores y nuevos en LEDGER_DATE_CORRECTED. En los cambios de horario se aplica la resolución de Europe/Madrid de Java (adelanto al siguiente horario válido en el salto de primavera). La SPA omite la fecha en altas de hoy para conservar el instante real del servidor; permite corregir el día desde la propia celda de las tablas.
