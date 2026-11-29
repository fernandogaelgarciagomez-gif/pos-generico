-- 001 — Esquema inicial de la nube (Supabase / Postgres). Fase 11.
-- Ver docs/07-multitienda-y-nube.md y decisiones 90–101.
--
-- Reglas generales
-- * Dinero en centavos (bigint) y cantidades en milésimas (bigint), igual que en la caja.
-- * La llave de cada renglón es el uuid que generó la caja (o la web). La caja sube con upsert por id.
-- * actualizado_en: cuándo se hizo el cambio (lo manda quien lo hizo). Si llega un cambio más viejo que lo que ya
--   hay, se ignora (gana el último cambio).
-- * cambio: número creciente que pone el servidor en cada alta o cambio. Las cajas bajan "lo que tenga cambio mayor
--   que el último que vi" (no depende del reloj de las PCs).
-- * Nada se borra: no hay permiso de DELETE para nadie desde la app ni la web.
-- * Quién puede qué:
--     DUENO   (web)  lee todo; edita catálogo, precios por tienda y nombre de tiendas.
--     TIENDA  (caja) lee y escribe solo los datos de su tienda; lee y escribe el catálogo común; lee las tiendas;
--                    traspasos: los que envía o recibe.
--   Las cuentas se dan de alta a mano (nube/CUENTAS.md); el registro público está desactivado.

-- =====================================================================================================
-- Base: tiendas, perfiles, funciones de ayuda
-- =====================================================================================================

CREATE SEQUENCE public.cambios;

CREATE TABLE public.tiendas (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  nombre text NOT NULL UNIQUE CHECK (length(trim(nombre)) > 0),
  creada_en timestamptz NOT NULL DEFAULT now(),
  actualizado_en timestamptz NOT NULL DEFAULT now(),
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.perfiles (
  usuario_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  rol text NOT NULL CHECK (rol IN ('DUENO', 'TIENDA')),
  tienda_id uuid REFERENCES public.tiendas(id),
  CHECK ((rol = 'DUENO' AND tienda_id IS NULL) OR (rol = 'TIENDA' AND tienda_id IS NOT NULL))
);

-- SECURITY DEFINER: leen perfiles sin pasar por sus propias reglas (evita recursión en las políticas).
CREATE FUNCTION public.mi_rol() RETURNS text
  LANGUAGE sql STABLE SECURITY DEFINER SET search_path = ''
  AS $$ SELECT rol FROM public.perfiles WHERE usuario_id = auth.uid() $$;

CREATE FUNCTION public.es_dueno() RETURNS boolean
  LANGUAGE sql STABLE SECURITY DEFINER SET search_path = ''
  AS $$ SELECT coalesce((SELECT rol = 'DUENO' FROM public.perfiles WHERE usuario_id = auth.uid()), false) $$;

CREATE FUNCTION public.mi_tienda() RETURNS uuid
  LANGUAGE sql STABLE SECURITY DEFINER SET search_path = ''
  AS $$ SELECT tienda_id FROM public.perfiles WHERE usuario_id = auth.uid() AND rol = 'TIENDA' $$;

-- Gana el último cambio + número de cambio del servidor. Corre antes de cada INSERT/UPDATE.
CREATE FUNCTION public.marcar_cambio() RETURNS trigger
  LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
  AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND NEW.actualizado_en < OLD.actualizado_en THEN
    RETURN NULL; -- llegó tarde un cambio más viejo: se ignora sin error
  END IF;
  NEW.cambio := nextval('public.cambios');
  NEW.subido_en := now();
  RETURN NEW;
END $$;

CREATE TRIGGER a_marcar_cambio BEFORE INSERT OR UPDATE ON public.tiendas
  FOR EACH ROW EXECUTE FUNCTION public.marcar_cambio();

-- =====================================================================================================
-- Catálogo común (decisión 93): mismo producto en todas las tiendas; precio, costo y mínimo por tienda.
-- =====================================================================================================

CREATE TABLE public.categorias (
  id uuid PRIMARY KEY,
  nombre text NOT NULL UNIQUE,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.productos (
  id uuid PRIMARY KEY,
  codigo text NOT NULL UNIQUE,              -- código de barras o clave interna (se empareja por aquí)
  nombre text NOT NULL,
  categoria_id uuid REFERENCES public.categorias(id),
  tipo_venta text NOT NULL CHECK (tipo_venta IN ('PIEZA', 'PESO', 'FRACCION')),
  unidad text NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX productos_nombre ON public.productos (nombre);

-- Lo que cada tienda decide de un producto. Lo editan la web (dueño) y la caja de esa tienda.
CREATE TABLE public.producto_tienda (
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  precio_venta bigint NOT NULL CHECK (precio_venta >= 0),   -- centavos por unidad
  costo bigint NOT NULL DEFAULT 0 CHECK (costo >= 0),       -- centavos por unidad
  stock_minimo bigint NOT NULL DEFAULT 5000,                -- milésimas
  activo boolean NOT NULL DEFAULT true,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (producto_id, tienda_id)
);

-- Stock: solo lo escribe la caja de esa tienda (sale de su kardex). Separado de producto_tienda para que un precio
-- editado en la web nunca pise un stock más nuevo.
CREATE TABLE public.existencias (
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  stock bigint NOT NULL,                                    -- milésimas
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (producto_id, tienda_id)
);

-- =====================================================================================================
-- Datos de cada tienda (los sube su caja). Quién lo hizo va como nombre: los usuarios no se suben (decisión 100).
-- =====================================================================================================

CREATE TABLE public.clientes (               -- solo el nombre (decisión 94); fiados separados por tienda
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  nombre text NOT NULL,
  saldo bigint NOT NULL DEFAULT 0,           -- centavos que debe (negativo = saldo a favor)
  activo boolean NOT NULL DEFAULT true,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.turnos (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  cajero text NOT NULL,
  abierto_en timestamptz NOT NULL,
  fondo_inicial bigint NOT NULL,
  cerrado_en timestamptz,
  estado text NOT NULL CHECK (estado IN ('ABIERTO', 'CERRADO')),
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.ventas (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  folio bigint NOT NULL,
  turno_id uuid NOT NULL REFERENCES public.turnos(id),
  cajero text NOT NULL,
  cliente_id uuid REFERENCES public.clientes(id),
  subtotal bigint NOT NULL,
  descuento bigint NOT NULL DEFAULT 0,
  total bigint NOT NULL,
  estado text NOT NULL CHECK (estado IN ('COMPLETADA', 'CANCELADA')),
  fecha timestamptz NOT NULL,
  cancelada_en timestamptz,
  cancelada_por text,
  autorizada_por text,
  motivo_cancelacion text,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tienda_id, folio)
);
CREATE INDEX ventas_tienda_fecha ON public.ventas (tienda_id, fecha);

CREATE TABLE public.venta_detalle (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  venta_id uuid NOT NULL REFERENCES public.ventas(id),
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  cantidad bigint NOT NULL,                  -- milésimas
  precio_unitario bigint NOT NULL,
  costo_unitario bigint NOT NULL,
  importe bigint NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX venta_detalle_venta ON public.venta_detalle (venta_id);
CREATE INDEX venta_detalle_producto ON public.venta_detalle (producto_id);

CREATE TABLE public.venta_pagos (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  venta_id uuid NOT NULL REFERENCES public.ventas(id),
  metodo text NOT NULL CHECK (metodo IN ('EFECTIVO', 'TARJETA', 'TRANSFERENCIA', 'FIADO')),
  monto bigint NOT NULL,
  recibido bigint,
  cambio_entregado bigint,                   -- "cambio" en la caja; aquí "cambio" es el número de sincronización
  referencia text,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX venta_pagos_venta ON public.venta_pagos (venta_id);

CREATE TABLE public.abonos (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  cliente_id uuid NOT NULL REFERENCES public.clientes(id),
  turno_id uuid NOT NULL REFERENCES public.turnos(id),
  cajero text NOT NULL,
  monto bigint NOT NULL,
  metodo text NOT NULL CHECK (metodo IN ('EFECTIVO', 'TARJETA', 'TRANSFERENCIA')),
  saldo_anterior bigint NOT NULL,
  saldo_nuevo bigint NOT NULL,
  fecha timestamptz NOT NULL,
  notas text,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX abonos_cliente ON public.abonos (cliente_id);

CREATE TABLE public.entradas_mercancia (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  cajero text NOT NULL,
  proveedor text,
  factura text,
  notas text,
  total_costo bigint NOT NULL,
  fecha timestamptz NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.entrada_detalle (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  entrada_id uuid NOT NULL REFERENCES public.entradas_mercancia(id),
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  cantidad bigint NOT NULL,
  costo_unitario bigint NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.movimientos_inventario (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  tipo text NOT NULL CHECK (tipo IN ('VENTA', 'CANCELACION', 'ENTRADA', 'AJUSTE', 'DEVOLUCION', 'SALIDA',
                                     'TRASPASO_SALIDA', 'TRASPASO_ENTRADA')),
  cantidad bigint NOT NULL,                  -- milésimas; positivo suma, negativo resta
  stock_resultante bigint NOT NULL,
  referencia_id uuid,                        -- uuid de la venta / entrada / devolución / salida / traspaso
  cajero text NOT NULL,
  motivo text,
  fecha timestamptz NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX movimientos_inventario_producto ON public.movimientos_inventario (tienda_id, producto_id, fecha);

CREATE TABLE public.movimientos_caja (       -- gastos e ingresos
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  turno_id uuid NOT NULL REFERENCES public.turnos(id),
  cajero text NOT NULL,
  tipo text NOT NULL CHECK (tipo IN ('ENTRADA', 'RETIRO')),
  monto bigint NOT NULL,
  concepto text NOT NULL,
  fecha timestamptz NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.cortes (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  turno_id uuid NOT NULL UNIQUE REFERENCES public.turnos(id),
  cajero text NOT NULL,
  fecha timestamptz NOT NULL,
  fondo_inicial bigint NOT NULL,
  ventas_efectivo bigint NOT NULL,
  ventas_tarjeta bigint NOT NULL,
  ventas_transferencia bigint NOT NULL,
  ventas_fiado bigint NOT NULL,
  abonos_efectivo bigint NOT NULL,
  abonos_otros bigint NOT NULL,
  entradas_caja bigint NOT NULL,
  retiros_caja bigint NOT NULL,
  efectivo_esperado bigint NOT NULL,
  efectivo_contado bigint NOT NULL,
  diferencia bigint NOT NULL,                -- contado - esperado
  num_ventas bigint NOT NULL,
  num_canceladas bigint NOT NULL,
  ganancia_estimada bigint NOT NULL,
  notas text,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX cortes_tienda_fecha ON public.cortes (tienda_id, fecha);

CREATE TABLE public.devoluciones (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  venta_id uuid NOT NULL REFERENCES public.ventas(id),
  turno_id uuid NOT NULL REFERENCES public.turnos(id),
  cajero text NOT NULL,
  autorizada_por text,
  motivo text NOT NULL,
  total bigint NOT NULL,
  fecha timestamptz NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.devolucion_detalle (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  devolucion_id uuid NOT NULL REFERENCES public.devoluciones(id),
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  cantidad bigint NOT NULL,
  importe bigint NOT NULL,
  costo_unitario bigint NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.salidas (                -- salidas sin cobro (uso interno, cortesías)
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  turno_id uuid REFERENCES public.turnos(id),
  cajero text NOT NULL,
  motivo text NOT NULL,
  fecha timestamptz NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.salida_detalle (
  id uuid PRIMARY KEY,
  tienda_id uuid NOT NULL REFERENCES public.tiendas(id),
  salida_id uuid NOT NULL REFERENCES public.salidas(id),
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  cantidad bigint NOT NULL,
  costo_unitario bigint NOT NULL,
  precio_unitario bigint NOT NULL,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);

-- =====================================================================================================
-- Traspasos entre tiendas (decisión 95)
-- =====================================================================================================

CREATE TABLE public.traspasos (
  id uuid PRIMARY KEY,
  folio bigint NOT NULL,                     -- consecutivo de la tienda que envía
  tienda_origen_id uuid NOT NULL REFERENCES public.tiendas(id),
  tienda_destino_id uuid NOT NULL REFERENCES public.tiendas(id),
  estado text NOT NULL CHECK (estado IN ('ENVIADO', 'RECIBIDO', 'RECIBIDO_CON_DIFERENCIA', 'CANCELADO')),
  enviado_en timestamptz NOT NULL,
  enviado_por text NOT NULL,
  recibido_en timestamptz,
  recibido_por text,
  cancelado_en timestamptz,
  cancelado_por text,
  notas text,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tienda_origen_id, folio),
  CHECK (tienda_origen_id <> tienda_destino_id)
);

CREATE TABLE public.traspaso_detalle (
  id uuid PRIMARY KEY,
  traspaso_id uuid NOT NULL REFERENCES public.traspasos(id),
  producto_id uuid NOT NULL REFERENCES public.productos(id),
  cantidad_enviada bigint NOT NULL CHECK (cantidad_enviada > 0),
  cantidad_recibida bigint CHECK (cantidad_recibida >= 0),
  costo_unitario bigint NOT NULL,
  nota_diferencia text,
  actualizado_en timestamptz NOT NULL,
  cambio bigint NOT NULL DEFAULT 0,
  subido_en timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX traspaso_detalle_traspaso ON public.traspaso_detalle (traspaso_id);

-- Qué puede cambiar cada tienda en un traspaso. El servidor (sin usuario, p. ej. restauraciones) puede todo.
CREATE FUNCTION public.validar_traspaso() RETURNS trigger
  LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
  AS $$
DECLARE
  yo uuid := public.mi_tienda();
BEGIN
  IF auth.uid() IS NULL THEN
    RETURN NEW;
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.tienda_origen_id IS DISTINCT FROM yo OR NEW.estado <> 'ENVIADO' THEN
      RAISE EXCEPTION 'Solo la tienda que envía puede crear el traspaso, y en estado ENVIADO';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.folio <> OLD.folio OR NEW.tienda_origen_id <> OLD.tienda_origen_id
     OR NEW.tienda_destino_id <> OLD.tienda_destino_id OR NEW.enviado_en <> OLD.enviado_en
     OR NEW.enviado_por <> OLD.enviado_por THEN
    RAISE EXCEPTION 'No se pueden cambiar los datos de envío de un traspaso';
  END IF;
  IF NEW.estado = OLD.estado THEN
    RETURN NEW;                              -- la caja volvió a subir lo mismo (o solo notas)
  END IF;
  IF OLD.estado <> 'ENVIADO' THEN
    RAISE EXCEPTION 'El traspaso ya está %', OLD.estado;
  END IF;
  IF NEW.estado = 'CANCELADO' AND yo IS DISTINCT FROM OLD.tienda_origen_id THEN
    RAISE EXCEPTION 'Solo la tienda que envía puede cancelar el traspaso';
  END IF;
  IF NEW.estado IN ('RECIBIDO', 'RECIBIDO_CON_DIFERENCIA') AND yo IS DISTINCT FROM OLD.tienda_destino_id THEN
    RAISE EXCEPTION 'Solo la tienda que recibe puede marcar el traspaso como recibido';
  END IF;
  RETURN NEW;
END $$;

CREATE FUNCTION public.validar_traspaso_detalle() RETURNS trigger
  LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
  AS $$
DECLARE
  yo uuid := public.mi_tienda();
  t public.traspasos;
BEGIN
  IF auth.uid() IS NULL THEN
    RETURN NEW;
  END IF;
  SELECT * INTO t FROM public.traspasos WHERE id = NEW.traspaso_id;
  IF TG_OP = 'INSERT' THEN
    IF t.tienda_origen_id IS DISTINCT FROM yo OR t.estado <> 'ENVIADO' THEN
      RAISE EXCEPTION 'Solo la tienda que envía agrega productos, mientras el traspaso está ENVIADO';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.traspaso_id <> OLD.traspaso_id OR NEW.producto_id <> OLD.producto_id
     OR NEW.cantidad_enviada <> OLD.cantidad_enviada OR NEW.costo_unitario <> OLD.costo_unitario THEN
    RAISE EXCEPTION 'No se puede cambiar lo enviado en un traspaso';
  END IF;
  IF (NEW.cantidad_recibida IS DISTINCT FROM OLD.cantidad_recibida
      OR NEW.nota_diferencia IS DISTINCT FROM OLD.nota_diferencia)
     AND yo IS DISTINCT FROM t.tienda_destino_id THEN
    RAISE EXCEPTION 'Solo la tienda que recibe anota lo recibido';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER b_validar BEFORE INSERT OR UPDATE ON public.traspasos
  FOR EACH ROW EXECUTE FUNCTION public.validar_traspaso();
CREATE TRIGGER b_validar BEFORE INSERT OR UPDATE ON public.traspaso_detalle
  FOR EACH ROW EXECUTE FUNCTION public.validar_traspaso_detalle();

-- =====================================================================================================
-- Triggers de cambio, índices de bajada, RLS y permisos para todas las tablas sincronizadas
-- =====================================================================================================

DO $$
DECLARE
  t text;
  catalogo text[] := ARRAY['categorias', 'productos'];
  por_tienda_editable_dueno text[] := ARRAY['producto_tienda'];
  por_tienda text[] := ARRAY['existencias', 'clientes', 'turnos', 'ventas', 'venta_detalle', 'venta_pagos',
    'abonos', 'entradas_mercancia', 'entrada_detalle', 'movimientos_inventario', 'movimientos_caja', 'cortes',
    'devoluciones', 'devolucion_detalle', 'salidas', 'salida_detalle'];
BEGIN
  FOREACH t IN ARRAY catalogo || por_tienda_editable_dueno || por_tienda || ARRAY['traspasos', 'traspaso_detalle']
  LOOP
    EXECUTE format('CREATE TRIGGER a_marcar_cambio BEFORE INSERT OR UPDATE ON public.%I '
                   'FOR EACH ROW EXECUTE FUNCTION public.marcar_cambio()', t);
    EXECUTE format('CREATE INDEX %I ON public.%I (cambio)', t || '_cambio', t);
    EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', t);
  END LOOP;

  -- Catálogo común: lo leen todos; lo escriben el dueño y las cajas.
  FOREACH t IN ARRAY catalogo LOOP
    EXECUTE format('CREATE POLICY leer ON public.%I FOR SELECT TO authenticated '
                   'USING ((SELECT public.mi_rol()) IS NOT NULL)', t);
    EXECUTE format('CREATE POLICY alta ON public.%I FOR INSERT TO authenticated '
                   'WITH CHECK ((SELECT public.mi_rol()) IS NOT NULL)', t);
    EXECUTE format('CREATE POLICY cambiar ON public.%I FOR UPDATE TO authenticated '
                   'USING ((SELECT public.mi_rol()) IS NOT NULL) WITH CHECK ((SELECT public.mi_rol()) IS NOT NULL)', t);
  END LOOP;

  -- Datos de cada tienda: el dueño lee todo; cada caja lee y escribe solo lo suyo.
  FOREACH t IN ARRAY por_tienda_editable_dueno || por_tienda LOOP
    EXECUTE format('CREATE POLICY leer ON public.%I FOR SELECT TO authenticated '
                   'USING ((SELECT public.es_dueno()) OR tienda_id = (SELECT public.mi_tienda()))', t);
    EXECUTE format('CREATE POLICY alta_caja ON public.%I FOR INSERT TO authenticated '
                   'WITH CHECK (tienda_id = (SELECT public.mi_tienda()))', t);
    EXECUTE format('CREATE POLICY cambiar_caja ON public.%I FOR UPDATE TO authenticated '
                   'USING (tienda_id = (SELECT public.mi_tienda())) WITH CHECK (tienda_id = (SELECT public.mi_tienda()))', t);
  END LOOP;

  -- Precios por tienda: además, el dueño los da de alta y los cambia desde la web.
  FOREACH t IN ARRAY por_tienda_editable_dueno LOOP
    EXECUTE format('CREATE POLICY alta_dueno ON public.%I FOR INSERT TO authenticated '
                   'WITH CHECK ((SELECT public.es_dueno()))', t);
    EXECUTE format('CREATE POLICY cambiar_dueno ON public.%I FOR UPDATE TO authenticated '
                   'USING ((SELECT public.es_dueno())) WITH CHECK ((SELECT public.es_dueno()))', t);
  END LOOP;
END $$;

-- Traspasos: los ven el dueño y las dos tiendas involucradas; las reglas finas están en validar_traspaso*().
CREATE POLICY leer ON public.traspasos FOR SELECT TO authenticated
  USING ((SELECT public.es_dueno())
         OR (SELECT public.mi_tienda()) IN (tienda_origen_id, tienda_destino_id));
CREATE POLICY alta ON public.traspasos FOR INSERT TO authenticated
  WITH CHECK (tienda_origen_id = (SELECT public.mi_tienda()));
CREATE POLICY cambiar ON public.traspasos FOR UPDATE TO authenticated
  USING ((SELECT public.mi_tienda()) IN (tienda_origen_id, tienda_destino_id))
  WITH CHECK ((SELECT public.mi_tienda()) IN (tienda_origen_id, tienda_destino_id));

CREATE POLICY leer ON public.traspaso_detalle FOR SELECT TO authenticated
  USING (EXISTS (SELECT 1 FROM public.traspasos t WHERE t.id = traspaso_id));   -- hereda las reglas de traspasos
CREATE POLICY alta ON public.traspaso_detalle FOR INSERT TO authenticated
  WITH CHECK (EXISTS (SELECT 1 FROM public.traspasos t WHERE t.id = traspaso_id
                      AND t.tienda_origen_id = (SELECT public.mi_tienda())));
CREATE POLICY cambiar ON public.traspaso_detalle FOR UPDATE TO authenticated
  USING (EXISTS (SELECT 1 FROM public.traspasos t WHERE t.id = traspaso_id
                 AND (SELECT public.mi_tienda()) IN (t.tienda_origen_id, t.tienda_destino_id)))
  WITH CHECK (EXISTS (SELECT 1 FROM public.traspasos t WHERE t.id = traspaso_id
                      AND (SELECT public.mi_tienda()) IN (t.tienda_origen_id, t.tienda_destino_id)));

-- Tiendas: todos los usuarios con perfil las leen (la caja necesita la lista para traspasar); el dueño cambia nombres.
ALTER TABLE public.tiendas ENABLE ROW LEVEL SECURITY;
CREATE POLICY leer ON public.tiendas FOR SELECT TO authenticated USING ((SELECT public.mi_rol()) IS NOT NULL);
CREATE POLICY cambiar ON public.tiendas FOR UPDATE TO authenticated
  USING ((SELECT public.es_dueno())) WITH CHECK ((SELECT public.es_dueno()));

-- Perfiles: cada quien ve el suyo; el dueño ve todos. Se dan de alta a mano (nube/CUENTAS.md).
ALTER TABLE public.perfiles ENABLE ROW LEVEL SECURITY;
CREATE POLICY leer ON public.perfiles FOR SELECT TO authenticated
  USING (usuario_id = auth.uid() OR (SELECT public.es_dueno()));

-- Permisos de tabla: sin acceso anónimo; nadie borra.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon, authenticated;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM anon, authenticated;
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO authenticated;
REVOKE INSERT, UPDATE ON public.perfiles FROM authenticated;
REVOKE INSERT ON public.tiendas FROM authenticated;
REVOKE EXECUTE ON FUNCTION public.marcar_cambio(), public.validar_traspaso(), public.validar_traspaso_detalle()
  FROM PUBLIC, anon, authenticated;

-- Versión del esquema de la nube.
CREATE TABLE public.esquema_version (version integer NOT NULL, aplicada_en timestamptz NOT NULL DEFAULT now());
ALTER TABLE public.esquema_version ENABLE ROW LEVEL SECURITY;
CREATE POLICY leer ON public.esquema_version FOR SELECT TO authenticated USING (true);
GRANT SELECT ON public.esquema_version TO authenticated;
INSERT INTO public.esquema_version (version) VALUES (1);
