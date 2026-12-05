# Varias tiendas + nube + web del dueño

Pedido del cliente (27/11/2026, ampliado el 29/11/2026): ver y administrar la tienda desde el celular **fuera de la
tienda**, y prepararse para una **segunda tienda** que abrirá pronto. Decisiones #90–#104 en `05-decisiones.md`.

## Idea general (opción A)
```
 Tienda 1: caja Java + pos.db ─┐                         ┌─ Web del dueño (celular / PC)
                               ├──► Supabase (Postgres) ◄┤   consulta + administración
 Tienda 2: caja Java + pos.db ─┘   plan gratis           └─ (solo el dueño)
                                        │
                     GitHub Actions (repo privado): respaldo cifrado cada domingo
```
- **Cada tienda vende con su caja de escritorio**, sin internet si hace falta. Su `pos.db` sigue siendo la fuente de
  verdad de **sus** ventas, turnos, cortes, stock y fiados. Cuando hay internet, sube lo nuevo y baja el catálogo.
- **La nube** junta las dos tiendas y guarda el **catálogo común**.
- **La web** la usa solo el dueño: ve las dos tiendas (por separado o juntas) y administra productos y precios.
- **Vender desde la web (opción B): pendiente**, no se hace ahora.

## Qué vive dónde
| Dato | Dónde manda | Se sincroniza |
|---|---|---|
| Ventas, detalle, pagos, cancelaciones, devoluciones | Caja de cada tienda | Sube |
| Turnos, cortes, gastos e ingresos (movimientos de caja) | Caja | Sube |
| Entradas de mercancía, salidas sin cobro, kardex | Caja | Sube |
| Stock | Caja (sale de su kardex) | Sube (la web lo ve, no lo cambia en v1) |
| Clientes y fiados | Caja, **separados por tienda** | Sube **solo el nombre** y los movimientos |
| Productos (código, nombre, categoría, tipo, unidad) | **Catálogo común** (web y cajas) | Sube y baja |
| Precio, costo, stock mínimo, activo | **Por tienda** (web y su caja) | Sube y baja |
| Categorías | Común | Sube y baja |
| Traspasos | Caja que envía / caja que recibe | Sube y baja |
| Usuarios de la caja y contraseñas | Solo en la caja | **No se suben** (la venta sube el nombre del cajero) |
| Teléfono y notas de clientes, bitácora | Solo en la caja | No se suben |

## Decisiones técnicas
- **La BD local conserva sus `id` enteros** (los DAOs y pantallas no cambian). Las tablas que se sincronizan
  ganan `uuid TEXT UNIQUE` y `actualizado_en`. En la nube, la llave es el `uuid` + `tienda_id`. Así la migración de
  los datos reales es pequeña y segura: solo agrega columnas y llena uuids.
- **Una `pos.db` = una tienda.** Tabla local `tienda` (uuid, nombre, vinculada a la nube sí/no).
- **Productos en común**: si una caja da de alta un código que ya existe en la nube, adopta el uuid de la nube (se
  empareja por código). Si cambian el mismo producto en la web y en una caja, gana el último cambio.
- **Sincronización** cada 5 minutos, al hacer el corte y con el botón "Sincronizar ahora" (la barra recuenta lo pendiente cada 30 s). Sube por lotes, con
  `upsert` por uuid (si se repite, no duplica). Sin internet, se acumula y sube después. En la barra superior:
  "Nube: al día" / "Nube: pendiente desde 9:40 p. m.".
- **Sin librerías nuevas en la caja** (Java `HttpClient` + un ayudante JSON pequeño), para que llegue por la
  actualización automática (#85) **sin ir a la tienda con instalador**.
- La caja entra a Supabase con una **cuenta técnica por tienda**. Las reglas por fila (RLS) solo la dejan escribir
  datos de su tienda y leer el catálogo y los traspasos que le tocan. La cuenta se vincula una vez en
  Configuración → Nube (solo admin) y se guarda el token, no la contraseña.
- **Dinero en centavos (`bigint`) y cantidades en milésimas** también en la nube. Las fechas locales se suben como
  `timestamptz` con la **zona horaria de la PC de esa tienda** (la caja ya la corrige al arrancar; en esta PC es
  `America/Mazatlan`), así dos tiendas en zonas distintas quedan bien. `actualizado_en` ya se guarda en UTC.
- **Web**: Vite + React + TypeScript, en la carpeta `web/` de este repo, alojada gratis en **Cloudflare Pages** e
  instalable como ícono en el celular (PWA). Solo lleva la llave pública de Supabase (es pública por diseño; la
  seguridad la dan las RLS). Registro público **desactivado**: solo existe la cuenta del dueño. Mismos colores azul
  marino.
- **Dos proyectos de Supabase** (el plan gratis permite dos): `pos-pruebas` y `pos-produccion`.
- El esquema de la nube va versionado en `nube/migraciones/NNN_descripcion.sql`.

## Traspasos entre tiendas
1. La tienda que envía crea el traspaso en la caja (destino, productos, cantidades). Su stock baja de inmediato
   (movimiento `TRASPASO_SALIDA`). Estado **ENVIADO**. Funciona sin internet y se sube después.
2. La tienda que recibe lo ve en su caja como "Por recibir" (necesita internet para enterarse) y confirma lo que llegó
   pieza por pieza. Su stock sube (`TRASPASO_ENTRADA`). Estado **RECIBIDO** o **RECIBIDO CON DIFERENCIA** (la
   diferencia queda anotada con motivo).
3. Se puede cancelar mientras siga ENVIADO: el stock regresa a la tienda que envió.
4. La web los muestra (pendientes y su historial). En v1 no se crean desde la web.

## Respaldos de la nube (automáticos, cada semana)
- **Repositorio privado aparte** (`pos-respaldos`) en GitHub. **No** en el repo del programa, que es público por las
  actualizaciones (#85).
- Workflow de GitHub Actions cada **domingo 3:00 a. m.** (y a mano con un botón): `pg_dump` de `pos-produccion` →
  cifrado con contraseña (`gpg --symmetric`) → se guarda como *artifact* con retención de **90 días** (unas 12 copias).
  Si falla, GitHub manda correo.
- Secretos en el repo: `SUPABASE_DB_URL` (cadena del **Session pooler**, sin contraseña: los servidores de GitHub
  no tienen IPv6), `SUPABASE_DB_PASSWORD` (contraseña de la base, aparte para no codificarla) y `RESPALDO_PASSWORD`
  (cifrado). **La contraseña de cifrado se guarda también fuera de GitHub**; sin ella, los respaldos no sirven.
- Cada copia **se restaura en un Postgres vacío dentro del mismo trabajo** y se comparan los renglones de cada tabla.
- Herramientas de Postgres de versión **igual o mayor** que la del proyecto (variable `PG_MAYOR`, 17 por defecto).
- Cómo restaurar en una emergencia: `nube/RESPALDOS.md` (ensayarlo una vez contra `pos-pruebas` antes de producción).
- Los respaldos locales diarios de cada caja (#23) siguen igual: son el segundo respaldo.

## Plan por fases
Cada fase cierra igual que las anteriores: compila, corre y cumple el criterio.

### Fase 10 — Preparar la caja para varias tiendas (sin nube)
**Hecha (29/11/2026).** Cómo quedó: la V4 no cambia los DAOs; **triggers** de SQLite llenan `uuid`/`actualizado_en`
al insertar y vuelven a marcar `sync_pendiente = 1` en cada cambio (detalle en el encabezado de
`V4__multitienda.sql` y en `02-base-de-datos.md`). Pruebas en `Fase10Test`. Para probar con el respaldo de la tienda:
`mvn test -Dtest=Fase10Test -Dpos.bdReal=C:\ruta\copia.db` (copia el archivo; nunca toca el original).
- Migración `V4__multitienda.sql`: tabla `tienda`; `uuid` y `actualizado_en` en las tablas que se sincronizan
  (llenar uuids a los datos existentes); tablas `traspasos` y `traspaso_detalle`; tipos de kardex
  `TRASPASO_SALIDA` y `TRASPASO_ENTRADA`; cola `sync_estado` (hasta dónde se subió cada tabla).
- Los DAOs llenan `uuid` y `actualizado_en` al insertar o cambiar.
- ✅ Criterio: la migración corre sobre **una copia del `pos.db` real** sin perder nada (mismos totales de ventas,
  cortes, stock y saldos antes y después); `mvn test` pasa.

### Fase 11 — Base de datos en la nube y respaldos
**Verificada en `pos-pruebas` (29/11/2026); falta que el respaldo semanal corra bien.** Esquema `nube/migraciones/001_esquema_inicial.sql` con 14
pruebas que pasan en PGlite (`nube/pruebas`): separación entre tiendas, sin anónimos, nadie borra, nadie se da
permisos, gana el último cambio, precios y stock por tienda, traspasos. Stock en tabla aparte (`existencias`), así un
precio editado en la web nunca pisa un stock más nuevo. Guías: `nube/CUENTAS.md` y `nube/RESPALDOS.md`. El respaldo
semanal también **restaura cada copia en un Postgres vacío y compara los conteos**. **`pos-pruebas` creado (29/11/2026)**: Postgres 17, registro público desactivado, migraciones 001 y 002 aplicadas
(la 002 quita `TRUNCATE`/`REFERENCES`/`TRIGGER` que Supabase dejaba a `anon`/`authenticated`), tiendas Centro y
Norte, cuenta del dueño y una por caja con sus perfiles. Verificado en el Supabase real: cada caja solo ve su
tienda, no puede escribir en la otra ni hacerse dueña; sin cuenta la API responde 401 y el registro público está
bloqueado. Repo privado `pos-respaldos` creado (workflow + secretos `SUPABASE_DB_URL` sin contraseña,
`SUPABASE_DB_PASSWORD`, `RESPALDO_PASSWORD`). **Pendiente**: la primera ejecución falló con "password authentication
failed" (la contraseña se tecleó a mano en el navegador integrado, donde no se puede copiar/pegar); volver a
generarla en Supabase y pegarla en el secreto desde Chrome, y relanzar.
- Esquema en `nube/migraciones/` (tiendas, catálogo, precios por tienda, todo lo que sube), RLS, cuentas técnicas
  por tienda y la del dueño. Registro público desactivado.
- Repo privado `pos-respaldos` con el workflow semanal; prueba de restaurar en `pos-pruebas`.
- ✅ Criterio: una cuenta de tienda no puede leer ni escribir datos de la otra tienda (probado); respaldo manual
  corre y se restaura.

### Fase 12 — Sincronización caja ↔ nube
**Hecha y probada contra `pos-pruebas` (29/11/2026)** con dos cajas en la PC del desarrollador:
Centro (copia de una base real en V2) subió todo su historial y los conteos y totales coinciden con la nube (4 ventas
$166.00, 3 cortes, 4 turnos, 8 movimientos de kardex, stock 25 pzas; fechas con su hora local). Norte (nueva) bajó el
catálogo inactivo y sin precio; un precio puesto por el dueño solo para Norte la activó a $3.50 sin tocar los $4.00
de Centro; una venta nueva en Centro subió sola en la vuelta automática (5 min) con pago, cambio y stock. Arreglo
salido de la prueba: la barra decía "al día" con ventas sin subir; ahora el estado se recuenta cada 30 s.
`service/nube/`: `SupabaseNube` (HTTP + sesión con refresh token que rota), `Sincronizador` (baja catálogo y precios
de su tienda emparejando por código/nombre; sube pendientes por lotes en orden de dependencias), `NubeService`
(vincular/desvincular/estado), `SincronizacionAutomatica` (cada 5 min, al corte y con "Sincronizar ahora").
Configuración → **Nube** (F5 vincular, F6 sincronizar ahora, F8 desvincular) y "Nube: al día / N por subir" en la barra
superior. Migración V5: tabla `nube` y fechas de cambio separadas en productos (`cat_actualizado_en`,
`precio_actualizado_en`) para que una venta no pise un precio puesto en la web. 9 pruebas de dos cajas contra una nube
en memoria (`Fase12Test`) + cliente HTTP contra un servidor local (`SupabaseNubeTest`).
**Volumen (05/12/2026):** `SincronizacionVolumenTest` (1,200 productos: 2 de cada 3 sin categoría, la mitad con costo
$0, algunos con precio $0, por peso, stock en cero o negativo, comillas y acentos) y la misma carga real contra
`pos-pruebas`: Centro subió los 1,200 en segundos y Norte los bajó completos (dos páginas de 1,000), sin categoría
donde no la había, inactivos hasta tener precio y con los nombres intactos. Sin categoría y sin costo no son error:
en la nube quedan vacía y $0 (las ganancias de esos productos salen infladas, como en la caja).
Para probar a mano: `nube/probar-dos-cajas.ps1` abre "centro" (copia de la base de esta PC) y "norte" (vacía).
- Configuración → Nube: vincular tienda, "Sincronizar ahora", estado. Carga inicial de todo el historial.
- Subida cada 5 min y al corte; bajada de catálogo y precios; emparejar productos por código.
- ✅ Criterio (en esta PC, dos cajas con `-Dpos.datos` distintos = tienda 1 y tienda 2 contra `pos-pruebas`):
  ventas y cortes de ambas llegan a la nube; un precio cambiado en la nube llega solo a su tienda; sin internet se
  sigue vendiendo y al volver sube todo sin duplicar.

### Fase 13 — Web del dueño
**Probada contra `pos-pruebas` (05/12/2026); falta publicarla en Cloudflare Pages.** "Hoy" cuadra con el Resumen del
día de Centro en los días con ventas (21, 22 y 29/11, incluido el fondo de 2 turnos el 21) y Cortes, Productos, Más
vendidos, Stock bajo, Fiados, Traspasos y Categorías coinciden con las cajas. Un precio editado en la web (Chicle en
Norte, $3.50 → $3.75) llegó a la caja Norte en su primera vuelta y Centro siguió en $4.00. Carpeta `web/` (ver
`web/README.md`). Migración `003_web_dueno.sql` (aplicada en `pos-pruebas` el 29/11/2026): tabla `latidos` y funciones
`resumen_dia`, `mas_vendidos`, `stock_bajo` con 6 pruebas nuevas en PGlite (el resumen cuadra con las fórmulas de la
caja, también en la frontera de medianoche de Mazatlán). La caja manda el latido al terminar cada vuelta
(`Sincronizador.latido`; si la nube no tiene la 003, solo lo anota en el log). Pantallas: Hoy, Ventas (con detalle),
Cortes, Productos (alta/edición, precio/costo/mínimo y "se vende aquí" por tienda), y en "Más": Más vendidos, Stock
bajo, Fiados, Traspasos, Categorías. Decisiones 105–108.
- Login; selector "Tienda 1 / Tienda 2 / Ambas"; "Actualizado hace X min" por tienda.
- **Consulta**: hoy (vendido, ventas, ganancia, efectivo en caja, gastos), ventas con detalle, cortes, stock bajo,
  fiados (nombre y saldo), más vendidos (día/semana/mes), traspasos.
- **Administración**: productos (alta, edición, desactivar), precio/costo/mínimo por tienda, categorías.
- Diseño para celular primero, ícono en la pantalla de inicio. Publicada en Cloudflare Pages.
- ✅ Criterio: desde el celular, con los datos de prueba, cada número de "Hoy" coincide con el Resumen del día de
  la caja; un precio editado en la web aparece en la caja tras sincronizar.

### Fase 14 — Traspasos en la caja
- Pantalla Traspasos (Enviar / Por recibir / Historial), con teclado y botones visibles (reglas de oro).
- ✅ Criterio: traspaso de la tienda 1 a la 2 con diferencia en una pieza; stock y kardex correctos en ambas;
  cancelar un ENVIADO regresa el stock.

### Fase 15 — Puesta en marcha
**Estado (05/12/2026)** — se entrega la tienda 1, **"Caro"**, antes de la Fase 14 (decisión 109):
- ✅ **Versión 0.4.0 publicada** en GitHub Releases (programa, actualización y `Punto-de-Venta-0.4.0-instalador.zip`).
  175 pruebas + `SincronizacionVolumenTest`. Probada con una copia de la base de la PC del desarrollador: V2 → V5
  sin perder ventas, cortes ni stock, con su respaldo automático `…_antes-de-actualizar-v2.db`.
- ✅ **`pos-produccion` creado** (`nube/README.md`): migraciones 001–003 verificadas (25 tablas, todas con RLS, sin
  permisos de más), registro público desactivado, tienda **Caro**, cuenta de la **dueña** (perfil `DUENO`) y cuenta
  técnica de **su caja** (perfil `TIENDA` de Caro). Los correos y contraseñas no van en este repo (es público;
  decisión 112): los guarda el desarrollador. Para el lugar en el plan gratis se pausó otro proyecto (decisión 111).
- ✅ `web/.env.produccion` (local, no se sube) con la URL y la llave publishable de producción.
- ✅ **Versión 0.4.1**: el instalador deja la caja vinculada (archivo `vinculo-nube.txt` solo en la USB; decisión
  113). Site URL de Supabase Auth en `pos-produccion` = https://tienda-caro.pages.dev.
- ⏳ **En la tienda**: instalar con el zip (decisión 110) y vincular (pasos abajo). Falta la copia del `pos.db` de la
  tienda para la prueba de la Fase 10: traerla en la USB.
- ✅ **Web publicada en https://tienda-caro.pages.dev** (Cloudflare Pages, contra `pos-produccion`; se vuelve a
  publicar con `web/publicar-web.ps1`). La dueña entra con su cuenta; estará vacía hasta que la caja se vincule.
- ⏳ **Respaldo semanal**: pasar `pos-respaldos` a producción (`nube/RESPALDOS.md`, "Cambiar a producción").

La versión con nube no lleva librerías nuevas (#99): las cajas con actualización automática que funcione la reciben
sin instalador. Mientras la caja no se vincule, la nube no hace nada y vende igual.
- **Antes de publicar**:
  1. Conseguir una copia del `pos.db` de la tienda (cualquier archivo de su carpeta `respaldos\`) y correr
     `mvn test -Dtest=Fase10Test -Dpos.bdReal=C:\ruta\copia.db`: mismos totales de ventas, cortes, stock y saldos
     antes y después de la V4/V5. (Pendiente de la Fase 10.)
  2. Crear `pos-produccion` (migraciones 001–003 en orden), la tienda real, la cuenta de su caja y la del dueño
     (`nube/CUENTAS.md`); apuntar el respaldo semanal (`pos-respaldos`) a esa base.
  3. Publicar la web contra `pos-produccion` (`npm run build:produccion`, `web/README.md`).
  4. Publicar la versión desde `multitienda` (subir a 0.4.0 en `pom.xml` → `empaquetar.ps1` → `publicar.ps1`).
- **En la tienda 1** (el admin de la caja, con internet):
  1. Configuración → Respaldos: Respaldar ahora (F5). Cerrar el programa y copiar a la USB la carpeta completa
     `%LOCALAPPDATA%\FGSistemas\POS` (con ella se regresa todo como estaba si algo falla).
  2. Instalar la 0.4.1 **ya conectada** (decisión 113): extraer `Punto-de-Venta-0.4.1-instalador.zip` en la USB y
     poner junto a `Instalar.bat` el archivo `vinculo-nube.txt` (plantilla: `instalador/vinculo-nube.ejemplo.txt`;
     URL y llave de producción ya escritas, falta el correo de la cuenta de la caja; el desarrollador lo tiene listo en
     `usb/vinculo-nube.txt`, que no se sube a git). `Instalar.bat` pide la contraseña de la cuenta de la caja (Enter
     para dejarla para después). Al abrir, la caja respalda y aplica V4 y V5 sola.
  3. Entrar con el admin de la caja: en segundos pregunta "Esta caja quedará como la tienda "Caro"… ¿Vincular?" → Sí.
     Arranca la carga inicial de todo el historial; la barra debe llegar a "Nube: al día". Si se prefiere revisar
     antes productos y ventas, contestar No y vincular después en Configuración → Nube (dirección, llave y correo ya
     escritos; solo se teclea la contraseña y F5). Sin el archivo, se vincula ahí mismo escribiendo todo a mano.
  4. Revisar en https://tienda-caro.pages.dev que "Hoy" y los cortes coincidan con la caja.
- **Tienda 2 (cuando abra)**: instalar, vincular como "Tienda 2"; el catálogo baja solo; capturar precios, stock
  inicial (entrada de mercancía o traspaso desde la tienda 1) y usuarios.

## Condiciones a decirle al cliente
- Las tiendas necesitan internet para que la web muestre datos recientes; sin internet siguen vendiendo.
- Depende de los planes gratuitos de Supabase, Cloudflare y GitHub (los límites están muy por encima de lo que usan
  dos tiendas pequeñas, pero los proveedores podrían cambiarlos).
- Los nombres de los clientes con fiado quedan guardados en la nube.
