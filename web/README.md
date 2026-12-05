# Web del dueño ("Mis tiendas")

Consulta y administración de las tiendas desde el celular (Fase 13, `docs/07-multitienda-y-nube.md`).
Vite + React + TypeScript; habla directo con Supabase usando la llave **publishable** (pública por diseño: la
seguridad la dan las reglas por fila). Solo entra la cuenta del dueño (decisión 108).

## Correr en esta PC
```
cd web
npm install
npm run dev        # http://localhost:5173 contra pos-pruebas (.env.pruebas)
npm test           # formatos de dinero/cantidades y fechas por zona horaria
```
Necesita la migración `nube/migraciones/003_web_dueno.sql` aplicada en el proyecto de Supabase.

## Pantallas
| Pantalla | Qué muestra | De dónde sale |
|---|---|---|
| Hoy | Vendido, ventas, ganancia, efectivo en caja, gastos, canceladas, formas de pago, ventas por hora | `resumen_dia()` (mismas fórmulas que la caja) |
| Ventas | Ventas de un día con su detalle y pagos | tabla `ventas` + detalle |
| Cortes | Cortes de 7/30/90 días; faltante en rojo | tabla `cortes` |
| Productos | Buscar, alta y edición; precio, costo, mínimo y "se vende aquí" por tienda | `productos` + `producto_tienda` |
| Más → Más vendidos | Día / 7 días / 30 días por importe | `mas_vendidos()` |
| Más → Stock bajo | Activos con stock ≤ mínimo | `stock_bajo()` |
| Más → Fiados | Saldos por cliente (solo el nombre sube a la nube) | `clientes` |
| Más → Traspasos | En camino e historial | `traspasos` + detalle |
| Más → Categorías | Agregar y renombrar | `categorias` |

Arriba: selector de tienda (Centro / Norte / Ambas) y "actualizado hace X min" por tienda (latido de cada caja;
ámbar si pasan más de 15 min o "por subir" si la caja tiene pendientes).

## Publicar (Cloudflare Pages)
**Publicada el 05/12/2026 en https://tienda-caro.pages.dev** (proyecto de Pages `tienda-caro`, cuenta de Cloudflare
del desarrollador), contra `pos-produccion`. Se sube con *Direct Upload* desde esta PC; para publicar cambios:
```
cd web
powershell -ExecutionPolicy Bypass -File .\publicar-web.ps1
```
(La primera vez en otra PC: `npx wrangler@3 login`. El script usa wrangler 3 desde una carpeta aparte: wrangler 4
intenta reconfigurar el proyecto Vite y falla.) Lo de abajo es la otra forma, conectando Pages al repositorio para que
publique solo en cada push; no se usa por ahora.

**Dirección de la web**: Cloudflare da gratis `https://<nombre-del-proyecto>.pages.dev`; el nombre se elige al crear el
proyecto (p. ej. `mis-tiendas` → `https://mis-tiendas.pages.dev`, si está libre). Un dominio propio
(`www.algo.com`) es opcional: se compra aparte (~US$10 al año) y se conecta en Pages → Custom domains.

1. El desarrollador crea la cuenta de Cloudflare y un proyecto de Pages conectado a este repositorio, rama
   **`multitienda`** (hasta que se una a `main`).
2. Configuración del build: directorio raíz `web`, comando `npm run build:produccion`, carpeta de salida `dist`.
   `web/.env.produccion` no se sube a git, así que en Cloudflare → Settings → Variables poner:
   `VITE_SUPABASE_URL=https://hyscjmgaghhtzrdgaehg.supabase.co`, `VITE_SUPABASE_LLAVE=` (la publishable de
   `pos-produccion` en `nube/README.md`) y `VITE_AMBIENTE=produccion`.
3. En el celular: abrir la dirección → menú del navegador → "Agregar a pantalla de inicio".
4. En Supabase → Authentication → URL Configuration, poner la dirección de la web como Site URL.
