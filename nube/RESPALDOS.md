# Respaldos de la nube (cada semana, automáticos)

Decisión 98. El plan gratis de Supabase no respalda; lo hace GitHub Actions en un **repositorio privado aparte**.
Los respaldos diarios locales de cada caja siguen funcionando igual: son el segundo respaldo.

## Poner los respaldos (una vez, ~10 minutos)
1. En GitHub crear un repositorio **privado** llamado `pos-respaldos` (vacío, con README). **No** usar el repo del
   programa: es público.
2. Agregar el archivo `.github/workflows/respaldo-semanal.yml` con el contenido de
   `nube/respaldos/respaldo-semanal.yml` (Add file → Create new file, y pegar).
3. **Settings → Secrets and variables → Actions → New repository secret**:
   - `SUPABASE_DB_URL`: cadena del **Session pooler** **sin** contraseña (ver `nube/CUENTAS.md` §5), quitando
     `:[YOUR-DATABASE-PASSWORD]`: `postgresql://postgres.xxxx@aws-0-us-west-1.pooler.supabase.com:5432/postgres`.
     La conexión directa no sirve: los servidores de GitHub no tienen IPv6. (No es secreta; se puede poner con
     `gh secret set SUPABASE_DB_URL -R <usuario>/pos-respaldos --body "<cadena>"`.)
   - `SUPABASE_DB_PASSWORD`: la contraseña de la base (**Project Settings → Database → Reset database password**;
     si no se puede copiar, escribir una propia de letras y números y guardarla).
   - `RESPALDO_PASSWORD`: una contraseña larga (12+ caracteres) solo para cifrar los respaldos.
4. **Guardar `RESPALDO_PASSWORD` también fuera de GitHub** (gestor de contraseñas o papel guardado con el cliente).
   GitHub no deja volver a verla, y sin ella los respaldos no se pueden abrir.
5. **Actions → Respaldo semanal → Run workflow** para probarlo ahora. Debe salir en verde.
6. En **Settings → Notifications** de tu cuenta de GitHub, dejar activado el correo de "Actions: failed workflows".

## Cambiar a producción (pendiente desde el 05/12/2026)
Hoy `pos-respaldos` apunta a `pos-pruebas` y su primera ejecución falló por la contraseña. Para respaldar
`pos-produccion` (desde Chrome, para poder copiar y pegar):
1. Supabase → `pos-produccion` → **Connect → Session pooler**: copiar la cadena y quitarle `:[YOUR-PASSWORD]`.
   Ponerla en el secreto `SUPABASE_DB_URL`.
2. **Project Settings → Database → Reset database password**, copiarla y pegarla en `SUPABASE_DB_PASSWORD`.
3. **Actions → Respaldo semanal → Run workflow**: debe salir en verde.

## Qué hace cada domingo (3:00 a. m.)
1. Copia completa del esquema `public` (todas las tiendas, el catálogo, las reglas) y de las cuentas (`auth.users`).
2. **La restaura en un Postgres vacío** dentro del mismo trabajo y compara los renglones de cada tabla. Si no
   coinciden, falla y llega el correo. La tabla con los conteos se ve en el resumen de cada ejecución.
3. La cifra (AES-256) y la guarda **90 días** (unas 12 copias). Las más viejas se borran solas.

Usa unos 3 de los 2,000 minutos gratis al mes de un repo privado.

## Restaurar (emergencia: se perdió o dañó la base de la nube)
Antes de restaurar, pensar si hace falta: las cajas tienen todas sus ventas en su `pos.db`. Si se borra la nube,
también se puede crear un proyecto nuevo y que cada caja vuelva a subir todo (carga inicial, Fase 12). El respaldo
de la nube hace falta sobre todo para lo que **solo vive en la nube**: catálogo y precios editados en la web,
cuentas y traspasos.

Se necesitan las herramientas de Postgres (misma versión que `PG_MAYOR`) y `gpg`. En Windows lo más sencillo es WSL
(`sudo apt install postgresql-client-17 gnupg`, con el repositorio de postgresql.org).

1. **Actions →** la ejecución del respaldo que se quiere **→ Artifacts →** descargar y descomprimir el `.zip`.
2. Abrir el respaldo:
   ```bash
   gpg --decrypt pos-respaldo-AAAA-MM-DD.tar.gz.gpg | tar xzf -     # pide RESPALDO_PASSWORD
   ```
   Queda la carpeta `respaldo/` con `public.dump`, `auth.sql`, `esquema_version.txt` y `conteo.txt`.
3. Crear un proyecto nuevo de Supabase (o usar uno vacío) y hacer los pasos 1 de `nube/CUENTAS.md` (sin aplicar
   el esquema: viene en el respaldo). Tomar su cadena del Session pooler como `$DESTINO`.
4. Restaurar primero las cuentas y luego todo lo demás:
   ```bash
   psql "$DESTINO" -v ON_ERROR_STOP=1 -f respaldo/auth.sql
   pg_restore --no-owner --dbname="$DESTINO" respaldo/public.dump
   ```
   Pueden salir avisos sobre `schema "public" already exists`: no importan. Cualquier otro error, detenerse.
5. Revisar que los conteos coincidan con `respaldo/conteo.txt`:
   ```sql
   SELECT 'ventas', count(*) FROM ventas UNION ALL SELECT 'productos', count(*) FROM productos;
   ```
6. En cada caja: Configuración → Nube → cambiar la dirección y la llave al proyecto nuevo (Fase 12) y sincronizar.
   En la web: cambiar la dirección y la llave (Fase 13).

> El paso 4 contra un proyecto de Supabase real aún no se ha ensayado (lo que sí se prueba cada semana es la
> restauración en un Postgres vacío). Ensayarlo una vez con `pos-pruebas` antes de ir a la tienda (Fase 15).
