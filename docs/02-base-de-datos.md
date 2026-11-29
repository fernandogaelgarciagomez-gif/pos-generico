# Base de datos (SQLite)

Archivo: `%LOCALAPPDATA%\FGSistemas\POS\pos.db`. Activar `PRAGMA foreign_keys = ON;` en cada conexión.
Fechas como `TEXT` ISO-8601 (`2026-11-21T14:30:00`). Dinero en **centavos** (`INTEGER`).
Cantidades y stock en **milésimas** (`INTEGER`): 1 pza = 1000, 0.250 kg = 250.
Migraciones versionadas en tabla `schema_version`.

```sql
CREATE TABLE schema_version (version INTEGER NOT NULL);

CREATE TABLE negocio (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  nombre TEXT NOT NULL,
  direccion TEXT, telefono TEXT, rfc TEXT,
  mensaje_ticket TEXT DEFAULT '¡Gracias por su compra!',
  logo_path TEXT,
  stock_minimo_default INTEGER DEFAULT 5000,      -- milésimas (5 unidades)
  permitir_stock_negativo INTEGER NOT NULL DEFAULT 0,
  metodo_tarjeta INTEGER NOT NULL DEFAULT 1,      -- métodos de pago habilitados
  metodo_transferencia INTEGER NOT NULL DEFAULT 1, -- (efectivo siempre habilitado)
  metodo_fiado INTEGER NOT NULL DEFAULT 1,
  descuento_maximo_pct INTEGER NOT NULL DEFAULT 20,
  respaldo_automatico INTEGER DEFAULT 1,
  dias_conservar_respaldos INTEGER DEFAULT 30
);

CREATE TABLE usuarios (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  nombre TEXT NOT NULL,
  usuario TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  rol TEXT NOT NULL CHECK (rol IN ('ADMIN','CAJERO')),
  activo INTEGER NOT NULL DEFAULT 1,
  creado_en TEXT NOT NULL
);

CREATE TABLE categorias (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  nombre TEXT NOT NULL UNIQUE
);

CREATE TABLE productos (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  codigo TEXT NOT NULL UNIQUE,          -- código de barras o clave interna
  nombre TEXT NOT NULL,
  categoria_id INTEGER REFERENCES categorias(id),
  precio_venta INTEGER NOT NULL,        -- centavos POR UNIDAD (pza, kg, m, l...)
  costo INTEGER NOT NULL DEFAULT 0,     -- centavos por unidad
  stock INTEGER NOT NULL DEFAULT 0,     -- milésimas
  stock_minimo INTEGER NOT NULL DEFAULT 5000, -- milésimas
  tipo_venta TEXT NOT NULL DEFAULT 'PIEZA'
    CHECK (tipo_venta IN ('PIEZA','PESO','FRACCION')),
  unidad TEXT NOT NULL DEFAULT 'pza',   -- PIEZA: pza/caja/paq · PESO: kg/g · FRACCION: m/l/cm
  activo INTEGER NOT NULL DEFAULT 1,
  creado_en TEXT NOT NULL
);
CREATE INDEX idx_productos_nombre ON productos(nombre);
CREATE INDEX idx_productos_categoria ON productos(categoria_id);

CREATE TABLE clientes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  nombre TEXT NOT NULL,
  telefono TEXT, notas TEXT,
  saldo INTEGER NOT NULL DEFAULT 0,     -- centavos que debe (se recalcula con movimientos)
  activo INTEGER NOT NULL DEFAULT 1,
  creado_en TEXT NOT NULL
);

CREATE TABLE turnos (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  abierto_en TEXT NOT NULL,
  fondo_inicial INTEGER NOT NULL,
  cerrado_en TEXT,
  estado TEXT NOT NULL CHECK (estado IN ('ABIERTO','CERRADO'))
);

CREATE TABLE ventas (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  folio INTEGER NOT NULL UNIQUE,
  turno_id INTEGER NOT NULL REFERENCES turnos(id),
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  cliente_id INTEGER REFERENCES clientes(id),   -- obligatorio si es fiado
  subtotal INTEGER NOT NULL,
  descuento INTEGER NOT NULL DEFAULT 0,
  total INTEGER NOT NULL,
  estado TEXT NOT NULL CHECK (estado IN ('COMPLETADA','CANCELADA')),
  fecha TEXT NOT NULL,
  cancelada_en TEXT,
  cancelada_por INTEGER REFERENCES usuarios(id),
  autorizada_por INTEGER REFERENCES usuarios(id),
  motivo_cancelacion TEXT
);

CREATE TABLE venta_detalle (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  venta_id INTEGER NOT NULL REFERENCES ventas(id),
  producto_id INTEGER NOT NULL REFERENCES productos(id),
  cantidad INTEGER NOT NULL,            -- milésimas
  precio_unitario INTEGER NOT NULL,     -- precio al momento de la venta
  costo_unitario INTEGER NOT NULL,
  importe INTEGER NOT NULL
);

-- Una venta puede pagarse con varios métodos (pago mixto)
CREATE TABLE venta_pagos (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  venta_id INTEGER NOT NULL REFERENCES ventas(id),
  metodo TEXT NOT NULL CHECK (metodo IN ('EFECTIVO','TARJETA','TRANSFERENCIA','FIADO')),
  monto INTEGER NOT NULL,
  recibido INTEGER,                     -- solo efectivo
  cambio INTEGER,                       -- solo efectivo
  referencia TEXT                       -- opcional: tarjeta / transferencia
);

CREATE TABLE abonos (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  cliente_id INTEGER NOT NULL REFERENCES clientes(id),
  turno_id INTEGER NOT NULL REFERENCES turnos(id),
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  monto INTEGER NOT NULL,
  metodo TEXT NOT NULL CHECK (metodo IN ('EFECTIVO','TARJETA','TRANSFERENCIA')),
  saldo_anterior INTEGER NOT NULL,
  saldo_nuevo INTEGER NOT NULL,
  fecha TEXT NOT NULL,
  notas TEXT
);

CREATE TABLE entradas_mercancia (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  proveedor TEXT, factura TEXT, notas TEXT,
  total_costo INTEGER NOT NULL,
  fecha TEXT NOT NULL
);

CREATE TABLE entrada_detalle (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  entrada_id INTEGER NOT NULL REFERENCES entradas_mercancia(id),
  producto_id INTEGER NOT NULL REFERENCES productos(id),
  cantidad INTEGER NOT NULL,            -- milésimas
  costo_unitario INTEGER NOT NULL
);

CREATE TABLE movimientos_inventario (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  producto_id INTEGER NOT NULL REFERENCES productos(id),
  tipo TEXT NOT NULL CHECK (tipo IN ('VENTA','CANCELACION','ENTRADA','AJUSTE')),
  cantidad INTEGER NOT NULL,            -- milésimas; positivo suma, negativo resta
  stock_resultante INTEGER NOT NULL,    -- milésimas
  referencia_id INTEGER,                -- id de venta / entrada
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  motivo TEXT,
  fecha TEXT NOT NULL
);

-- Entradas y salidas de efectivo que no son ventas (pago a proveedor, retiro, etc.)
CREATE TABLE movimientos_caja (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  turno_id INTEGER NOT NULL REFERENCES turnos(id),
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  tipo TEXT NOT NULL CHECK (tipo IN ('ENTRADA','RETIRO')),
  monto INTEGER NOT NULL,
  concepto TEXT NOT NULL,
  fecha TEXT NOT NULL
);

CREATE TABLE cortes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  turno_id INTEGER NOT NULL UNIQUE REFERENCES turnos(id),
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  fecha TEXT NOT NULL,
  fondo_inicial INTEGER NOT NULL,
  ventas_efectivo INTEGER NOT NULL,
  ventas_tarjeta INTEGER NOT NULL,
  ventas_transferencia INTEGER NOT NULL,
  ventas_fiado INTEGER NOT NULL,
  abonos_efectivo INTEGER NOT NULL,
  abonos_otros INTEGER NOT NULL,
  entradas_caja INTEGER NOT NULL,
  retiros_caja INTEGER NOT NULL,
  efectivo_esperado INTEGER NOT NULL,
  efectivo_contado INTEGER NOT NULL,
  diferencia INTEGER NOT NULL,          -- contado - esperado
  num_ventas INTEGER NOT NULL,
  num_canceladas INTEGER NOT NULL,
  ganancia_estimada INTEGER NOT NULL,
  notas TEXT
);

CREATE TABLE bitacora (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  usuario_id INTEGER REFERENCES usuarios(id),
  accion TEXT NOT NULL,
  detalle TEXT,
  fecha TEXT NOT NULL
);
```

## V2 — Devoluciones (Fase 9)
```sql
CREATE TABLE devoluciones (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  venta_id INTEGER NOT NULL REFERENCES ventas(id),
  turno_id INTEGER NOT NULL REFERENCES turnos(id),   -- turno en que se devolvió (de ahí sale el efectivo)
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  autorizada_por INTEGER REFERENCES usuarios(id),
  motivo TEXT NOT NULL,
  total INTEGER NOT NULL,                             -- centavos reembolsados
  fecha TEXT NOT NULL
);
CREATE TABLE devolucion_detalle (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  devolucion_id INTEGER NOT NULL REFERENCES devoluciones(id),
  producto_id INTEGER NOT NULL REFERENCES productos(id),
  cantidad INTEGER NOT NULL,                          -- milésimas
  importe INTEGER NOT NULL,                           -- centavos
  costo_unitario INTEGER NOT NULL
);
```
`movimientos_inventario.tipo` admite además `'DEVOLUCION'` (la migración reconstruye la tabla).
El reembolso se registra también como `movimientos_caja` tipo RETIRO.

## V4 — Varias tiendas y sincronización (Fase 10)
Script: `src/main/resources/db/V4__multitienda.sql` (ver `docs/07-multitienda-y-nube.md`).
- `tienda` (un renglón): `uuid`, `nombre`, `vinculada`. Una `pos.db` = una tienda.
- `sync_estado (clave, valor)`: hasta dónde se bajó cada cosa de la nube.
- Tablas que se sincronizan (categorias, productos, clientes, turnos, ventas, venta_detalle, venta_pagos, abonos,
  entradas_mercancia, entrada_detalle, movimientos_inventario, movimientos_caja, cortes, devoluciones,
  devolucion_detalle, salidas, salida_detalle, traspasos, traspaso_detalle) tienen además:
  `uuid TEXT UNIQUE`, `actualizado_en TEXT` (UTC `AAAA-MM-DDTHH:MM:SS.sssZ`), `sync_pendiente INTEGER` (1 = falta subir).
  Los llenan **triggers** (`trg_<tabla>_alta`, `trg_<tabla>_cambio`); los DAOs no los tocan.
  El sincronizador marca subido con `UPDATE … SET sync_pendiente = 0 WHERE id = ? AND actualizado_en = ?`, y al bajar
  datos escribe él mismo `uuid`, `actualizado_en` y `sync_pendiente = 0`.
- `traspasos` (folio por tienda de origen, tiendas por uuid + nombre, estado ENVIADO / RECIBIDO /
  RECIBIDO_CON_DIFERENCIA / CANCELADO, quién envió/recibió/canceló como nombre) y `traspaso_detalle`
  (cantidad enviada y recibida en milésimas, costo unitario, nota de diferencia).
- `movimientos_inventario.tipo` admite además `'TRASPASO_SALIDA'` y `'TRASPASO_ENTRADA'`.
- `Migraciones.dividir` mantiene un `CREATE TRIGGER` completo hasta su `END`.

## V5 — Conexión con la nube (Fase 12)
- `nube` (un renglón al vincular): url, llave publishable, correo de la cuenta de la caja, usuario_id, refresh_token
  (la sesión; nunca la contraseña), vinculada_en, ultima_sync_en, ultimo_error, ultimo_error_en.
- `productos.cat_actualizado_en` (código, nombre, categoría, tipo, unidad) y `productos.precio_actualizado_en`
  (precio, costo, mínimo, activo): fechas de cambio por grupo, llenadas por triggers. `actualizado_en` sigue
  cambiando con el stock. Así cada grupo gana el último cambio por separado.

## Reglas
- `folio` de venta consecutivo: `SELECT COALESCE(MAX(folio),0)+1` dentro de la transacción.
- `clientes.saldo` se actualiza en la misma transacción que la venta a fiado o el abono.
- `stock` puede quedar negativo solo si `negocio.permitir_stock_negativo = 1` (por defecto: no).
- Productos `PIEZA`: cantidades múltiplos de 1000 (enteras). `PESO`/`FRACCION`: hasta 3 decimales.
- `importe = round(precio_unitario × cantidad / 1000)` HALF_UP, en enteros.
- Índices recomendados para reportes: `ventas(turno_id)`, `ventas(fecha)`, `venta_pagos(venta_id)`,
  `venta_detalle(venta_id)`, `abonos(cliente_id)`, `abonos(turno_id)`,
  `movimientos_inventario(producto_id)`, `movimientos_caja(turno_id)`, `cortes(fecha)`.
