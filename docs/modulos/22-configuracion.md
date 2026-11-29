# 22 — Configuración

Solo admin (menú `F9` o `9`). Pantalla con pestañas; `Ctrl+Tab` / `Ctrl+Shift+Tab` cambian de pestaña
y ponen el foco en su primer campo.

**Guardar**: un solo botón **[Ctrl+S] Guardar** en la barra inferior guarda todas las pestañas a la vez
(decisión 52). El logo, las categorías y los respaldos se aplican al momento con su propio botón.
`Esc` regresa al menú; si hay cambios sin guardar pide confirmación. Cada guardado queda en bitácora
(`CONFIGURACION`) con lo que cambió.

## Pestaña Negocio
- Nombre (obligatorio), dirección, teléfono, RFC (se guarda en mayúsculas), mensaje para ticket.
- Logo (decisión 54): **[Ctrl+L] Elegir logo…** abre el diálogo del sistema (única acción que lo usa),
  PNG o JPG de hasta 5 MB. Se copia a `data/img/logo.png` y se ve en vista previa.
  **[Ctrl+Shift+L] Quitar logo**.
- Los cambios se reflejan en login, barra superior y exportaciones (la barra se refresca al guardar).

## Pestaña Inventario
- Stock mínimo por defecto para productos nuevos (en unidades, hasta 3 decimales; se guarda en milésimas).
- Permitir vender sin stock (stock negativo): casilla (default No).
- Categorías (decisión 53), se aplican al momento: tabla Categoría · Productos.
  `Ins`/`Ctrl+N` nueva, `Enter` renombrar, `Supr` quitar (solo si ningún producto la usa).

## Pestaña Ventas
- Métodos de pago habilitados (casillas): Efectivo (siempre, deshabilitada), Tarjeta, Transferencia, Fiado.
  Tarjeta y transferencia también aplican a los abonos de fiados.
- Descuento máximo que se puede autorizar (0–100 %).

## Pestaña Respaldos
- Ver `23-respaldos.md`.

## Pestaña Actualizaciones (decisión 85)
- Versión instalada, **Buscar actualizaciones (F5)** y **Descargar e instalar (F6)** con las novedades de la versión.
- Instalar: respaldo → descarga con verificación de huella SHA-256 → el programa se cierra y se abre solo con la
  versión nueva; al abrir dice si salió bien. Si la versión necesita el instalador completo, lo indica con la liga.
- Al entrar al menú, el admin ve un aviso (una vez al día) si hay versión nueva. Sin internet no se muestra nada.

## Pestaña Nube (Fase 12, `docs/07-multitienda-y-nube.md`)
- **Estado**: tienda vinculada, "todo al día" / "N registros por subir" / último error, cuenta, última sincronización.
- **Vincular esta caja (F5)**: dirección (`https://xxxx.supabase.co`), llave **publishable**, correo y contraseña de la
  cuenta **de la caja** (no la del dueño). Entra, dice a qué tienda quedará ligada y pide confirmar. La contraseña no
  se guarda (solo la sesión). Rechaza la llave secret, `http://`, la cuenta del dueño y una tienda que ya tiene
  ventas de otra caja (decisión 104).
- **Sincronizar ahora (F6)** y **Desvincular (F8)** (no borra nada, ni aquí ni en la nube).
- No entra en "Guardar" (Ctrl+S): cada botón se aplica al momento. Permiso `CONFIGURACION`.

## Pestaña Acerca de
- Nombre de la app, versión, "Desarrollado por FG Sistemas", contacto (`AppConfig.CONTACTO_*`; si está
  vacío no se muestra), carpeta de datos, versión de la BD y de Java.

## Notas para que sea genérico
- Todo texto que dependa del negocio sale de la tabla `negocio`, nunca hardcodeado.
- Permiso `CONFIGURACION` validado en `NegocioService`; categorías con `EDITAR_INVENTARIO`.

## Criterios de aceptación
- [ ] Cambiar el nombre del negocio se ve en la barra superior al guardar y en el login al cerrar sesión.
- [ ] Deshabilitar un método de pago lo oculta en el cobro.
- [x] Nube (probado contra `pos-pruebas` el 29/11/2026): vincular con la cuenta de la caja sube el historial y la barra superior llega a "Nube: al día"; con la
      contraseña mala dice "Correo o contraseña incorrectos" y no guarda nada.
- [ ] El logo elegido se ve en el login.
- [ ] Una categoría con productos no se puede quitar; renombrarla cambia el nombre en sus productos.
- [ ] Salir con cambios sin guardar pide confirmación.
