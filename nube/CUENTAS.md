# Alta de Supabase, tiendas y cuentas

Las cuentas las crea el desarrollador (decisión 97). Se hace dos veces: primero `pos-pruebas` (para probar en la PC
del desarrollador) y, antes de ir a la tienda, `pos-produccion`. El plan gratis permite dos proyectos.

## 1. Proyecto
1. Crear cuenta en <https://supabase.com> y un proyecto: nombre `pos-pruebas` (o `pos-produccion`), región
   **West US (North California)** (la más cercana al noroeste de México), plan **Free**.
2. Guardar la **contraseña de la base de datos** que pide al crearlo (se usa para los respaldos).
3. **Authentication → Sign In / Providers**:
   - **Desactivar "Allow new users to sign up"** (nadie se registra solo).
   - Email: activado. "Confirm email" puede quedar activado: las cuentas se crean ya confirmadas (paso 3).

## 2. Esquema
**SQL Editor → New query**: pegar `nube/migraciones/001_esquema_inicial.sql` y **Run**; después, en otra consulta,
`002_permisos.sql`. Si Supabase avisa *"Potential issue detected… tables without enabling Row Level Security"*, elegir
**Run without RLS**: es una falsa alarma (el script activa RLS dentro de un bloque `DO` que el aviso no revisa).
Revisar que no quede nada abierto:
```sql
SELECT max(version) FROM esquema_version;                                   -- 2 (o la última)
SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND NOT rowsecurity;   -- ninguna
SELECT grantee, table_name, privilege_type FROM information_schema.role_table_grants
 WHERE table_schema = 'public' AND (grantee = 'anon'
   OR (grantee = 'authenticated' AND privilege_type NOT IN ('SELECT', 'INSERT', 'UPDATE')));  -- ninguno
```
Las siguientes migraciones (`002_…`, `003_…`) se aplican igual, en orden, una sola vez cada una.

## 3. Tiendas
```sql
INSERT INTO tiendas (nombre) VALUES ('Centro') RETURNING id;   -- tienda actual
-- cuando abra la segunda:
INSERT INTO tiendas (nombre) VALUES ('Norte') RETURNING id;
```
(El nombre es el que verá el dueño en la web; se puede cambiar después.)

## 4. Cuentas
**Authentication → Users → Add user → Create new user**, con **Auto Confirm User** marcado:

| Cuenta | Correo (ejemplo) | Para qué |
|---|---|---|
| Dueño | el correo del cliente | Entrar a la web. Contraseña: la elige el cliente (o se la das y la cambia). |
| Caja de cada tienda | `correo.del.negocio+caja-centro@gmail.com` | La caja la usa para sincronizar. Contraseña larga al azar; solo se teclea una vez en Configuración → Nube. |

(El `+caja-centro` es una variante del mismo correo de Gmail: llega al mismo buzón y no hay que crear otro correo.)

Después, darles su papel (cambiar correos e id de tienda):
```sql
INSERT INTO perfiles (usuario_id, rol, tienda_id)
  SELECT id, 'DUENO', NULL FROM auth.users WHERE email = 'correo.del.cliente@gmail.com';

INSERT INTO perfiles (usuario_id, rol, tienda_id)
  SELECT id, 'TIENDA', '<id de la tienda Centro>' FROM auth.users
  WHERE email = 'correo.del.negocio+caja-centro@gmail.com';
```
Una cuenta sin renglón en `perfiles` no ve nada aunque entre.

## 5. Datos que necesitan la caja y la web
**Project Settings → API Keys** (o el botón **Connect**):
- **Project URL** (`https://xxxx.supabase.co`).
- Llave **publishable** / **anon** (pública; la seguridad la dan las reglas por tienda).
- **Nunca** usar la llave **secret / service_role** en la caja ni en la web: se salta todas las reglas.

Para los respaldos (`nube/RESPALDOS.md`): **Connect → Session pooler** → copiar la cadena de conexión
(`postgresql://postgres.xxxx:[CONTRASEÑA]@aws-0-us-west-1.pooler.supabase.com:5432/postgres`) y poner la
contraseña de la base.

## Avisos del plan gratis
- Un proyecto sin uso por 7 días se **pausa** (pos-pruebas puede pausarse; se reactiva desde el panel). Producción no
  se pausa porque las cajas sincronizan todos los días.
- No trae respaldos automáticos: por eso existe `nube/RESPALDOS.md`.
