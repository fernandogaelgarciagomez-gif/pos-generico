-- V5 (Fase 12): conexión con la nube y fechas de cambio por grupo en productos.
-- Ver docs/07-multitienda-y-nube.md.

-- Conexión de esta caja con Supabase (un renglón cuando está vinculada).
-- Se guarda el refresh token de la sesión, nunca la contraseña.
CREATE TABLE nube (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  url TEXT NOT NULL,
  llave TEXT NOT NULL,                  -- llave publishable (pública)
  correo TEXT NOT NULL,                 -- cuenta técnica de la caja
  usuario_id TEXT,
  refresh_token TEXT,
  vinculada_en TEXT NOT NULL,
  ultima_sync_en TEXT,                  -- hora local de la última sincronización completa
  ultimo_error TEXT,
  ultimo_error_en TEXT
);

-- productos.actualizado_en cambia con cada venta (el stock). Para que un precio viejo de la caja no le gane a uno
-- nuevo de la web, el catálogo y el precio llevan su propia fecha de cambio:
--   cat_actualizado_en     código, nombre, categoría, tipo de venta, unidad  (productos en la nube)
--   precio_actualizado_en  precio, costo, mínimo, activo                     (producto_tienda en la nube)
--   actualizado_en         todo lo demás, incluido el stock                  (existencias en la nube)
-- Mismo formato que actualizado_en (UTC con milisegundos). Si una sentencia ya trae la fecha (lo que baja de la
-- nube), los triggers no la tocan.
ALTER TABLE productos ADD COLUMN cat_actualizado_en TEXT;
ALTER TABLE productos ADD COLUMN precio_actualizado_en TEXT;
UPDATE productos SET cat_actualizado_en = actualizado_en, precio_actualizado_en = actualizado_en;

CREATE TRIGGER trg_productos_alta_grupos AFTER INSERT ON productos FOR EACH ROW
WHEN NEW.cat_actualizado_en IS NULL OR NEW.precio_actualizado_en IS NULL
BEGIN
  UPDATE productos SET
    cat_actualizado_en = COALESCE(NEW.cat_actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    precio_actualizado_en = COALESCE(NEW.precio_actualizado_en, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
  WHERE id = NEW.id;
END;

CREATE TRIGGER trg_productos_cambio_catalogo AFTER UPDATE ON productos FOR EACH ROW
WHEN NEW.cat_actualizado_en IS OLD.cat_actualizado_en
 AND (NEW.codigo IS NOT OLD.codigo OR NEW.nombre IS NOT OLD.nombre OR NEW.categoria_id IS NOT OLD.categoria_id
      OR NEW.tipo_venta IS NOT OLD.tipo_venta OR NEW.unidad IS NOT OLD.unidad)
BEGIN
  UPDATE productos SET cat_actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now') WHERE id = NEW.id;
END;

CREATE TRIGGER trg_productos_cambio_precio AFTER UPDATE ON productos FOR EACH ROW
WHEN NEW.precio_actualizado_en IS OLD.precio_actualizado_en
 AND (NEW.precio_venta IS NOT OLD.precio_venta OR NEW.costo IS NOT OLD.costo OR NEW.stock_minimo IS NOT OLD.stock_minimo
      OR NEW.activo IS NOT OLD.activo)
BEGIN
  UPDATE productos SET precio_actualizado_en = strftime('%Y-%m-%dT%H:%M:%fZ', 'now') WHERE id = NEW.id;
END;
