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
1. El desarrollador crea la cuenta de Cloudflare y un proyecto de Pages conectado a este repositorio.
2. Configuración del build: directorio raíz `web`, comando `npm run build` (pruebas) o `npm run build:produccion`
   (crear antes `web/.env.produccion` copiando `.env.produccion.ejemplo`, o poner las variables
   `VITE_SUPABASE_URL`, `VITE_SUPABASE_LLAVE`, `VITE_AMBIENTE=produccion` en Cloudflare), carpeta de salida `dist`.
3. En el celular: abrir la dirección → menú del navegador → "Agregar a pantalla de inicio".
4. En Supabase → Authentication → URL Configuration, poner la dirección de la web como Site URL.
