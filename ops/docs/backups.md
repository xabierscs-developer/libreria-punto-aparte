# Copias de seguridad y restic

## Qué genera la aplicación

- `mysqldump --single-transaction --triggers` → ficheros `papeleria-AAAAMMDD-HHMMSS-N.sql` en `/backups` dentro del contenedor del backend.
- Programación: cron `app.backup-cron` (por defecto 22:00). Se activa en Ajustes → carpeta de destino `/backups` y copia diaria «Activada». También existen «Descargar copia ahora» y `POST /api/v1/backup/run`.
- Rotación en la propia carpeta: 7 diarias, 4 semanales y 12 mensuales (la más reciente de cada periodo). Solo toca ficheros con ese patrón de nombre (test: `BackupRotationTest`).
- La verificación de la copia es básica (fichero no vacío). **Una copia no restaurada no está probada**: ver «Restauración».

## Volumen y restic

`/backups` debe ser un volumen con nombre o un bind mount del host (p. ej. `/srv/libreria/backups`), con propietario UID 10001 (usuario `papeleria` de la imagen). restic corre en el **host** (o en un contenedor con el mismo volumen montado en solo lectura) y recoge ese directorio:

```
restic -r <repositorio> backup /srv/libreria/backups --tag libreria-punto-aparte
restic -r <repositorio> forget --keep-daily 14 --keep-weekly 8 --keep-monthly 24 --prune
```

- Lánzalo con un timer de systemd **después** de la copia de la aplicación (22:00): p. ej. 22:30 diario.
- Contraseña del repositorio en un fichero (`RESTIC_PASSWORD_FILE`), no en la línea de comandos.
- El repositorio restic debe estar fuera del disco del servidor (otro equipo o almacenamiento remoto).
- Comprueba periódicamente `restic check` y haz una restauración de prueba.
- Los `.sql` contienen saldos de clientes: repositorio cifrado y acceso limitado.

## Restauración

1. Parar el backend (`docker compose stop backend`).
2. Recuperar el fichero: `restic restore latest --target /tmp/restore --include '*/papeleria-*.sql'`.
3. Cargarlo en una base vacía: `mysql -h <host> -u root -p papeleria < papeleria-AAAAMMDD-HHMMSS-N.sql`.
4. Arrancar el backend y comprobar `/api/v1/health` (reconciliación correcta).

Pendiente: ensayar este procedimiento completo (ver `PENDIENTE.md`).
