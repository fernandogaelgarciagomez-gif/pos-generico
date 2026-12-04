-- 003 — Lo que necesita la web del dueño. Fase 13.
-- * latidos: cada caja avisa al terminar cada vuelta de sincronización (hora del servidor, lo que le falta por subir
--   y su zona horaria). La web muestra "Actualizado hace X min" y calcula "hoy" con la zona de cada tienda.
-- * Funciones de consulta que hacen las cuentas en el servidor (no se bajan todas las ventas al celular). Son
--   SECURITY INVOKER: corren con los permisos de quien llama, así que las reglas por fila (RLS) siguen mandando
--   (el dueño ve todo; una caja solo lo suyo; sin cuenta, nada).
-- * resumen_dia() hace las mismas cuentas que la caja (ResumenDao + ResumenCaja), para que "Hoy" en la web
--   coincida con el Resumen del día de la caja.

-- =====================================================================================================
-- Latidos
-- =====================================================================================================

CREATE TABLE public.latidos (
  tienda_id uuid PRIMARY KEY REFERENCES public.tiendas(id),
  visto_en timestamptz NOT NULL DEFAULT now(),      -- la pone el servidor (no depende del reloj de la PC)
  pendientes bigint NOT NULL DEFAULT 0,             -- renglones que la caja aún no subía al terminar la vuelta
  zona_horaria text NOT NULL DEFAULT 'America/Mazatlan',
  version_caja text
);

CREATE FUNCTION public.marcar_latido() RETURNS trigger
  LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
  AS $$
BEGIN
  PERFORM now() AT TIME ZONE NEW.zona_horaria;      -- zona inválida: error aquí, no después en las consultas
  NEW.visto_en := now();
  RETURN NEW;
END $$;

CREATE TRIGGER a_marcar_latido BEFORE INSERT OR UPDATE ON public.latidos
  FOR EACH ROW EXECUTE FUNCTION public.marcar_latido();
REVOKE EXECUTE ON FUNCTION public.marcar_latido() FROM PUBLIC, anon, authenticated;

ALTER TABLE public.latidos ENABLE ROW LEVEL SECURITY;
CREATE POLICY leer ON public.latidos FOR SELECT TO authenticated
  USING ((SELECT public.es_dueno()) OR tienda_id = (SELECT public.mi_tienda()));
CREATE POLICY alta_caja ON public.latidos FOR INSERT TO authenticated
  WITH CHECK (tienda_id = (SELECT public.mi_tienda()));
CREATE POLICY cambiar_caja ON public.latidos FOR UPDATE TO authenticated
  USING (tienda_id = (SELECT public.mi_tienda())) WITH CHECK (tienda_id = (SELECT public.mi_tienda()));
GRANT SELECT, INSERT, UPDATE ON public.latidos TO authenticated;

-- Zona horaria de una tienda (la que reportó su caja; Mazatlán si aún no reporta).
CREATE FUNCTION public.zona_de(p_tienda uuid) RETURNS text
  LANGUAGE sql STABLE SET search_path = ''
  AS $$ SELECT coalesce((SELECT zona_horaria FROM public.latidos WHERE tienda_id = p_tienda), 'America/Mazatlan') $$;

-- =====================================================================================================
-- Resumen de un día de una tienda (igual que el Resumen del día de la caja)
-- =====================================================================================================

CREATE FUNCTION public.resumen_dia(p_tienda uuid, p_dia date) RETURNS jsonb
  LANGUAGE sql STABLE SET search_path = ''
  AS $$
WITH r AS (
  SELECT (p_dia::timestamp AT TIME ZONE public.zona_de(p_tienda)) AS desde,
         ((p_dia + 1)::timestamp AT TIME ZONE public.zona_de(p_tienda)) AS hasta,
         public.zona_de(p_tienda) AS zona
),
v AS (
  SELECT v.* FROM public.ventas v, r
  WHERE v.tienda_id = p_tienda AND v.fecha >= r.desde AND v.fecha < r.hasta
),
pagos AS (
  SELECT p.metodo, sum(p.monto) AS monto FROM public.venta_pagos p JOIN v ON v.id = p.venta_id
  WHERE v.estado = 'COMPLETADA' GROUP BY p.metodo
),
ab AS (
  SELECT a.metodo, sum(a.monto) AS monto FROM public.abonos a, r
  WHERE a.tienda_id = p_tienda AND a.fecha >= r.desde AND a.fecha < r.hasta GROUP BY a.metodo
),
mc AS (
  SELECT m.tipo, sum(m.monto) AS monto FROM public.movimientos_caja m, r
  WHERE m.tienda_id = p_tienda AND m.fecha >= r.desde AND m.fecha < r.hasta GROUP BY m.tipo
),
cifras AS (
  SELECT
    (SELECT coalesce(sum(t.fondo_inicial), 0) FROM public.turnos t, r
      WHERE t.tienda_id = p_tienda AND t.abierto_en >= r.desde AND t.abierto_en < r.hasta) AS fondo,
    (SELECT count(*) FROM v WHERE estado = 'COMPLETADA') AS num_ventas,
    (SELECT coalesce(sum(total), 0) FROM v WHERE estado = 'COMPLETADA') AS total,
    (SELECT coalesce(sum(descuento), 0) FROM v WHERE estado = 'COMPLETADA') AS descuentos,
    (SELECT count(*) FROM v WHERE estado = 'CANCELADA') AS num_canceladas,
    (SELECT coalesce(sum(total), 0) FROM v WHERE estado = 'CANCELADA') AS monto_canceladas,
    (SELECT coalesce(sum(monto), 0) FROM pagos WHERE metodo = 'EFECTIVO') AS ventas_efectivo,
    (SELECT coalesce(sum(monto), 0) FROM pagos WHERE metodo = 'TARJETA') AS ventas_tarjeta,
    (SELECT coalesce(sum(monto), 0) FROM pagos WHERE metodo = 'TRANSFERENCIA') AS ventas_transferencia,
    (SELECT coalesce(sum(monto), 0) FROM pagos WHERE metodo = 'FIADO') AS ventas_fiado,
    (SELECT coalesce(sum(monto), 0) FROM ab WHERE metodo = 'EFECTIVO') AS abonos_efectivo,
    (SELECT coalesce(sum(monto), 0) FROM ab WHERE metodo <> 'EFECTIVO') AS abonos_otros,
    (SELECT coalesce(sum(monto), 0) FROM mc WHERE tipo = 'ENTRADA') AS entradas,
    (SELECT coalesce(sum(monto), 0) FROM mc WHERE tipo = 'RETIRO') AS retiros,
    -- Ganancia: Σ importe − costo × cantidad por renglón (redondeo al centavo por renglón, como la caja),
    -- menos lo devuelto, menos los descuentos.
    (SELECT coalesce(sum(d.importe - round(d.costo_unitario::numeric * d.cantidad / 1000)), 0)
       FROM public.venta_detalle d JOIN v ON v.id = d.venta_id WHERE v.estado = 'COMPLETADA')
    - (SELECT coalesce(sum(dd.importe - round(dd.costo_unitario::numeric * dd.cantidad / 1000)), 0)
         FROM public.devolucion_detalle dd JOIN public.devoluciones d ON d.id = dd.devolucion_id, r
        WHERE d.tienda_id = p_tienda AND d.fecha >= r.desde AND d.fecha < r.hasta)
    - (SELECT coalesce(sum(descuento), 0) FROM v WHERE estado = 'COMPLETADA') AS ganancia,
    (SELECT coalesce(jsonb_agg(coalesce(h.monto, 0) ORDER BY g.hora), '[]'::jsonb)
       FROM generate_series(0, 23) AS g(hora)
       LEFT JOIN (SELECT extract(hour FROM v.fecha AT TIME ZONE r.zona)::int AS hora, sum(v.total) AS monto
                    FROM v, r WHERE v.estado = 'COMPLETADA' GROUP BY 1) h ON h.hora = g.hora) AS por_hora
)
SELECT jsonb_build_object(
  'tienda_id', p_tienda,
  'dia', p_dia,
  'fondo', fondo,
  'num_ventas', num_ventas,
  'total', total,
  'descuentos', descuentos,
  'num_canceladas', num_canceladas,
  'monto_canceladas', monto_canceladas,
  'ventas_efectivo', ventas_efectivo,
  'ventas_tarjeta', ventas_tarjeta,
  'ventas_transferencia', ventas_transferencia,
  'ventas_fiado', ventas_fiado,
  'abonos_efectivo', abonos_efectivo,
  'abonos_otros', abonos_otros,
  'entradas', entradas,
  'retiros', retiros,
  'efectivo_esperado', fondo + ventas_efectivo + abonos_efectivo + entradas - retiros,
  'ganancia', ganancia,
  'por_hora', por_hora
) FROM cifras
$$;

-- =====================================================================================================
-- Más vendidos en un rango de días (cada tienda con su zona). Ordenado por importe, como la caja.
-- =====================================================================================================

CREATE FUNCTION public.mas_vendidos(p_tiendas uuid[], p_desde date, p_hasta date, p_limite int DEFAULT 20)
  RETURNS TABLE (producto_id uuid, codigo text, nombre text, tipo_venta text, unidad text,
                 cantidad bigint, importe bigint)
  LANGUAGE sql STABLE SET search_path = ''
  AS $$
SELECT p.id, p.codigo, p.nombre, p.tipo_venta, p.unidad, sum(d.cantidad)::bigint, sum(d.importe)::bigint
FROM public.venta_detalle d
JOIN public.ventas v ON v.id = d.venta_id
JOIN public.productos p ON p.id = d.producto_id
WHERE v.estado = 'COMPLETADA'
  AND v.tienda_id = ANY (p_tiendas)
  AND v.fecha >= (p_desde::timestamp AT TIME ZONE public.zona_de(v.tienda_id))
  AND v.fecha < ((p_hasta + 1)::timestamp AT TIME ZONE public.zona_de(v.tienda_id))
GROUP BY p.id
ORDER BY sum(d.importe) DESC, p.nombre
LIMIT least(greatest(p_limite, 1), 200)
$$;

-- =====================================================================================================
-- Stock bajo: activos con stock <= mínimo (PostgREST no compara dos columnas, por eso es función).
-- =====================================================================================================

CREATE FUNCTION public.stock_bajo(p_tiendas uuid[])
  RETURNS TABLE (tienda_id uuid, producto_id uuid, codigo text, nombre text, tipo_venta text, unidad text,
                 stock bigint, stock_minimo bigint)
  LANGUAGE sql STABLE SET search_path = ''
  AS $$
SELECT pt.tienda_id, p.id, p.codigo, p.nombre, p.tipo_venta, p.unidad, coalesce(e.stock, 0), pt.stock_minimo
FROM public.producto_tienda pt
JOIN public.productos p ON p.id = pt.producto_id
LEFT JOIN public.existencias e ON e.producto_id = pt.producto_id AND e.tienda_id = pt.tienda_id
WHERE pt.activo AND pt.tienda_id = ANY (p_tiendas) AND coalesce(e.stock, 0) <= pt.stock_minimo
ORDER BY coalesce(e.stock, 0) - pt.stock_minimo, p.nombre
$$;

-- Funciones nuevas: solo para usuarios con cuenta (igual las frenarían las RLS, pero no se dejan abiertas).
REVOKE EXECUTE ON FUNCTION public.zona_de(uuid), public.resumen_dia(uuid, date),
  public.mas_vendidos(uuid[], date, date, int), public.stock_bajo(uuid[]) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.zona_de(uuid), public.resumen_dia(uuid, date),
  public.mas_vendidos(uuid[], date, date, int), public.stock_bajo(uuid[]) TO authenticated;

INSERT INTO public.esquema_version (version) VALUES (3);
