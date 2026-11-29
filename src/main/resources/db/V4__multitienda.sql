-- V4 (Fase 10): preparar la caja para varias tiendas y para sincronizar con la nube.
-- Ver docs/07-multitienda-y-nube.md y decisiones 90–101.
--
-- La BD local conserva sus id enteros. Cada tabla que se sincroniza gana:
--   uuid            identificador global (llave en la nube); se llena solo al insertar.
--   actualizado_en  último cambio, UTC 'AAAA-MM-DDTHH:MM:SS.sssZ'; se actualiza solo en cada UPDATE.
--   sync_pendiente  1 = falta subirlo a la nube. Los datos existentes quedan en 1 (carga inicial).
-- Los triggers hacen esto sin cambiar los DAOs. Para marcar un renglón como subido, el sincronizador hace
--   UPDATE t SET sync_pendiente = 0 WHERE id = ? AND actualizado_en = ?
-- (si cambió mientras se subía, no se marca y se vuelve a subir). Al bajar datos de la nube, el sincronizador
-- escribe uuid, actualizado_en y sync_pendiente = 0 él mismo, y los triggers no intervienen.
-- No se sincronizan: negocio, usuarios (contraseñas), bitacora.

-- Una pos.db = una tienda. El uuid se reemplaza por el de la nube al vincular la tienda (Fase 12).
CREATE TABLE tienda (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  uuid TEXT NOT NULL,
  nombre TEXT NOT NULL,
  vinculada INTEGER NOT NULL DEFAULT 0
);
INSERT INTO tienda (id, uuid, nombre)
  VALUES (1, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), COALESCE((SELECT nombre FROM negocio WHERE id = 1), 'Tienda 1'));

-- Hasta dónde se ha bajado cada cosa de la nube (Fase 12).
CREATE TABLE sync_estado (
  clave TEXT PRIMARY KEY,
  valor TEXT
);

-- movimientos_inventario: tipos de traspaso + columnas de sincronización (se reconstruye por el CHECK).
CREATE TABLE movimientos_inventario_v4 (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  producto_id INTEGER NOT NULL REFERENCES productos(id),
  tipo TEXT NOT NULL CHECK (tipo IN ('VENTA','CANCELACION','ENTRADA','AJUSTE','DEVOLUCION','SALIDA',
                                     'TRASPASO_SALIDA','TRASPASO_ENTRADA')),
  cantidad INTEGER NOT NULL,
  stock_resultante INTEGER NOT NULL,
  referencia_id INTEGER,
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id),
  motivo TEXT,
  fecha TEXT NOT NULL,
  uuid TEXT,
  actualizado_en TEXT,
  sync_pendiente INTEGER NOT NULL DEFAULT 1
);
INSERT INTO movimientos_inventario_v4 (id, producto_id, tipo, cantidad, stock_resultante, referencia_id, usuario_id,
  motivo, fecha)
  SELECT id, producto_id, tipo, cantidad, stock_resultante, referencia_id, usuario_id, motivo, fecha
  FROM movimientos_inventario;
DROP TABLE movimientos_inventario;
ALTER TABLE movimientos_inventario_v4 RENAME TO movimientos_inventario;
CREATE INDEX idx_mov_inv_producto ON movimientos_inventario(producto_id);
UPDATE movimientos_inventario SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_movimientos_inventario_uuid ON movimientos_inventario(uuid);
CREATE INDEX idx_movimientos_inventario_sync ON movimientos_inventario(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_movimientos_inventario_alta AFTER INSERT ON movimientos_inventario FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE movimientos_inventario SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_movimientos_inventario_cambio AFTER UPDATE ON movimientos_inventario FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE movimientos_inventario SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- Traspasos entre tiendas (Fase 14). El mismo traspaso existe en las dos tiendas con el mismo uuid.
-- Los usuarios no se comparten entre tiendas: quién envió/recibió se guarda como nombre.
CREATE TABLE traspasos (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  folio INTEGER NOT NULL,                     -- consecutivo de la tienda que envía
  tienda_origen_uuid TEXT NOT NULL,
  tienda_origen_nombre TEXT NOT NULL,
  tienda_destino_uuid TEXT NOT NULL,
  tienda_destino_nombre TEXT NOT NULL,
  estado TEXT NOT NULL CHECK (estado IN ('ENVIADO','RECIBIDO','RECIBIDO_CON_DIFERENCIA','CANCELADO')),
  enviado_en TEXT NOT NULL,
  enviado_por TEXT NOT NULL,
  recibido_en TEXT,
  recibido_por TEXT,
  cancelado_en TEXT,
  cancelado_por TEXT,
  notas TEXT,
  uuid TEXT,
  actualizado_en TEXT,
  sync_pendiente INTEGER NOT NULL DEFAULT 1,
  UNIQUE (tienda_origen_uuid, folio)
);
CREATE INDEX idx_traspasos_estado ON traspasos(estado);

CREATE TABLE traspaso_detalle (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  traspaso_id INTEGER NOT NULL REFERENCES traspasos(id),
  producto_id INTEGER NOT NULL REFERENCES productos(id),
  cantidad_enviada INTEGER NOT NULL,          -- milésimas
  cantidad_recibida INTEGER,                  -- milésimas; NULL mientras no se recibe
  costo_unitario INTEGER NOT NULL,            -- centavos, costo en la tienda que envía
  nota_diferencia TEXT,
  uuid TEXT,
  actualizado_en TEXT,
  sync_pendiente INTEGER NOT NULL DEFAULT 1
);
CREATE INDEX idx_traspaso_detalle_traspaso ON traspaso_detalle(traspaso_id);

CREATE UNIQUE INDEX idx_traspasos_uuid ON traspasos(uuid);
CREATE INDEX idx_traspasos_sync ON traspasos(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_traspasos_alta AFTER INSERT ON traspasos FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE traspasos SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_traspasos_cambio AFTER UPDATE ON traspasos FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE traspasos SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

CREATE UNIQUE INDEX idx_traspaso_detalle_uuid ON traspaso_detalle(uuid);
CREATE INDEX idx_traspaso_detalle_sync ON traspaso_detalle(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_traspaso_detalle_alta AFTER INSERT ON traspaso_detalle FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE traspaso_detalle SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_traspaso_detalle_cambio AFTER UPDATE ON traspaso_detalle FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE traspaso_detalle SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- Resto de las tablas que se sincronizan: columnas, uuids de los datos existentes, índices y triggers.
-- categorias
ALTER TABLE categorias ADD COLUMN uuid TEXT;
ALTER TABLE categorias ADD COLUMN actualizado_en TEXT;
ALTER TABLE categorias ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE categorias SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_categorias_uuid ON categorias(uuid);
CREATE INDEX idx_categorias_sync ON categorias(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_categorias_alta AFTER INSERT ON categorias FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE categorias SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_categorias_cambio AFTER UPDATE ON categorias FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE categorias SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- productos
ALTER TABLE productos ADD COLUMN uuid TEXT;
ALTER TABLE productos ADD COLUMN actualizado_en TEXT;
ALTER TABLE productos ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE productos SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_productos_uuid ON productos(uuid);
CREATE INDEX idx_productos_sync ON productos(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_productos_alta AFTER INSERT ON productos FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE productos SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_productos_cambio AFTER UPDATE ON productos FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE productos SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- clientes
ALTER TABLE clientes ADD COLUMN uuid TEXT;
ALTER TABLE clientes ADD COLUMN actualizado_en TEXT;
ALTER TABLE clientes ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE clientes SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_clientes_uuid ON clientes(uuid);
CREATE INDEX idx_clientes_sync ON clientes(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_clientes_alta AFTER INSERT ON clientes FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE clientes SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_clientes_cambio AFTER UPDATE ON clientes FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE clientes SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- turnos
ALTER TABLE turnos ADD COLUMN uuid TEXT;
ALTER TABLE turnos ADD COLUMN actualizado_en TEXT;
ALTER TABLE turnos ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE turnos SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_turnos_uuid ON turnos(uuid);
CREATE INDEX idx_turnos_sync ON turnos(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_turnos_alta AFTER INSERT ON turnos FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE turnos SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_turnos_cambio AFTER UPDATE ON turnos FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE turnos SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- ventas
ALTER TABLE ventas ADD COLUMN uuid TEXT;
ALTER TABLE ventas ADD COLUMN actualizado_en TEXT;
ALTER TABLE ventas ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE ventas SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_ventas_uuid ON ventas(uuid);
CREATE INDEX idx_ventas_sync ON ventas(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_ventas_alta AFTER INSERT ON ventas FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE ventas SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_ventas_cambio AFTER UPDATE ON ventas FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE ventas SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- venta_detalle
ALTER TABLE venta_detalle ADD COLUMN uuid TEXT;
ALTER TABLE venta_detalle ADD COLUMN actualizado_en TEXT;
ALTER TABLE venta_detalle ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE venta_detalle SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_venta_detalle_uuid ON venta_detalle(uuid);
CREATE INDEX idx_venta_detalle_sync ON venta_detalle(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_venta_detalle_alta AFTER INSERT ON venta_detalle FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE venta_detalle SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_venta_detalle_cambio AFTER UPDATE ON venta_detalle FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE venta_detalle SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- venta_pagos
ALTER TABLE venta_pagos ADD COLUMN uuid TEXT;
ALTER TABLE venta_pagos ADD COLUMN actualizado_en TEXT;
ALTER TABLE venta_pagos ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE venta_pagos SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_venta_pagos_uuid ON venta_pagos(uuid);
CREATE INDEX idx_venta_pagos_sync ON venta_pagos(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_venta_pagos_alta AFTER INSERT ON venta_pagos FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE venta_pagos SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_venta_pagos_cambio AFTER UPDATE ON venta_pagos FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE venta_pagos SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- abonos
ALTER TABLE abonos ADD COLUMN uuid TEXT;
ALTER TABLE abonos ADD COLUMN actualizado_en TEXT;
ALTER TABLE abonos ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE abonos SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_abonos_uuid ON abonos(uuid);
CREATE INDEX idx_abonos_sync ON abonos(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_abonos_alta AFTER INSERT ON abonos FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE abonos SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_abonos_cambio AFTER UPDATE ON abonos FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE abonos SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- entradas_mercancia
ALTER TABLE entradas_mercancia ADD COLUMN uuid TEXT;
ALTER TABLE entradas_mercancia ADD COLUMN actualizado_en TEXT;
ALTER TABLE entradas_mercancia ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE entradas_mercancia SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_entradas_mercancia_uuid ON entradas_mercancia(uuid);
CREATE INDEX idx_entradas_mercancia_sync ON entradas_mercancia(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_entradas_mercancia_alta AFTER INSERT ON entradas_mercancia FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE entradas_mercancia SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_entradas_mercancia_cambio AFTER UPDATE ON entradas_mercancia FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE entradas_mercancia SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- entrada_detalle
ALTER TABLE entrada_detalle ADD COLUMN uuid TEXT;
ALTER TABLE entrada_detalle ADD COLUMN actualizado_en TEXT;
ALTER TABLE entrada_detalle ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE entrada_detalle SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_entrada_detalle_uuid ON entrada_detalle(uuid);
CREATE INDEX idx_entrada_detalle_sync ON entrada_detalle(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_entrada_detalle_alta AFTER INSERT ON entrada_detalle FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE entrada_detalle SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_entrada_detalle_cambio AFTER UPDATE ON entrada_detalle FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE entrada_detalle SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- movimientos_caja
ALTER TABLE movimientos_caja ADD COLUMN uuid TEXT;
ALTER TABLE movimientos_caja ADD COLUMN actualizado_en TEXT;
ALTER TABLE movimientos_caja ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE movimientos_caja SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_movimientos_caja_uuid ON movimientos_caja(uuid);
CREATE INDEX idx_movimientos_caja_sync ON movimientos_caja(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_movimientos_caja_alta AFTER INSERT ON movimientos_caja FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE movimientos_caja SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_movimientos_caja_cambio AFTER UPDATE ON movimientos_caja FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE movimientos_caja SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- cortes
ALTER TABLE cortes ADD COLUMN uuid TEXT;
ALTER TABLE cortes ADD COLUMN actualizado_en TEXT;
ALTER TABLE cortes ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE cortes SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_cortes_uuid ON cortes(uuid);
CREATE INDEX idx_cortes_sync ON cortes(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_cortes_alta AFTER INSERT ON cortes FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE cortes SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_cortes_cambio AFTER UPDATE ON cortes FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE cortes SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- devoluciones
ALTER TABLE devoluciones ADD COLUMN uuid TEXT;
ALTER TABLE devoluciones ADD COLUMN actualizado_en TEXT;
ALTER TABLE devoluciones ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE devoluciones SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_devoluciones_uuid ON devoluciones(uuid);
CREATE INDEX idx_devoluciones_sync ON devoluciones(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_devoluciones_alta AFTER INSERT ON devoluciones FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE devoluciones SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_devoluciones_cambio AFTER UPDATE ON devoluciones FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE devoluciones SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- devolucion_detalle
ALTER TABLE devolucion_detalle ADD COLUMN uuid TEXT;
ALTER TABLE devolucion_detalle ADD COLUMN actualizado_en TEXT;
ALTER TABLE devolucion_detalle ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE devolucion_detalle SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_devolucion_detalle_uuid ON devolucion_detalle(uuid);
CREATE INDEX idx_devolucion_detalle_sync ON devolucion_detalle(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_devolucion_detalle_alta AFTER INSERT ON devolucion_detalle FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE devolucion_detalle SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_devolucion_detalle_cambio AFTER UPDATE ON devolucion_detalle FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE devolucion_detalle SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- salidas
ALTER TABLE salidas ADD COLUMN uuid TEXT;
ALTER TABLE salidas ADD COLUMN actualizado_en TEXT;
ALTER TABLE salidas ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE salidas SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_salidas_uuid ON salidas(uuid);
CREATE INDEX idx_salidas_sync ON salidas(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_salidas_alta AFTER INSERT ON salidas FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE salidas SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_salidas_cambio AFTER UPDATE ON salidas FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE salidas SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

-- salida_detalle
ALTER TABLE salida_detalle ADD COLUMN uuid TEXT;
ALTER TABLE salida_detalle ADD COLUMN actualizado_en TEXT;
ALTER TABLE salida_detalle ADD COLUMN sync_pendiente INTEGER NOT NULL DEFAULT 1;
UPDATE salida_detalle SET uuid = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))), actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now');
CREATE UNIQUE INDEX idx_salida_detalle_uuid ON salida_detalle(uuid);
CREATE INDEX idx_salida_detalle_sync ON salida_detalle(sync_pendiente) WHERE sync_pendiente = 1;
CREATE TRIGGER trg_salida_detalle_alta AFTER INSERT ON salida_detalle FOR EACH ROW
WHEN NEW.uuid IS NULL OR NEW.actualizado_en IS NULL
BEGIN
  UPDATE salida_detalle SET uuid = COALESCE(NEW.uuid, lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || substr('89AB', 1 + (abs(random()) % 4), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))),
    actualizado_en = COALESCE(NEW.actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')) WHERE id = NEW.id;
END;
CREATE TRIGGER trg_salida_detalle_cambio AFTER UPDATE ON salida_detalle FOR EACH ROW
WHEN NEW.actualizado_en IS OLD.actualizado_en AND NEW.sync_pendiente IS OLD.sync_pendiente
BEGIN
  UPDATE salida_detalle SET actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now'), sync_pendiente = 1 WHERE id = NEW.id;
END;

