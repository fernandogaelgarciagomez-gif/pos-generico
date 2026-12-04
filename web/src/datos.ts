// Todo lo que la web lee y escribe en la nube. Las reglas por fila (RLS) deciden qué ve cada cuenta; la web solo
// deja entrar al dueño. Las cuentas pesadas (resumen del día, más vendidos, stock bajo) las hace el servidor
// (nube/migraciones/003_web_dueno.sql).
import { supabase } from './supabase';
import type { TipoVenta } from './formato';
import { rango, ZONA_DEFAULT } from './fechas';

export interface Tienda {
  id: string;
  nombre: string;
  zona: string;
  vistoEn: string | null;
  pendientes: number;
  versionCaja: string | null;
}

export interface Resumen {
  tienda_id: string;
  dia: string;
  fondo: number;
  num_ventas: number;
  total: number;
  descuentos: number;
  num_canceladas: number;
  monto_canceladas: number;
  ventas_efectivo: number;
  ventas_tarjeta: number;
  ventas_transferencia: number;
  ventas_fiado: number;
  abonos_efectivo: number;
  abonos_otros: number;
  entradas: number;
  retiros: number;
  efectivo_esperado: number;
  ganancia: number;
  por_hora: number[];
}

export interface ProductoMin {
  nombre: string;
  codigo?: string;
  unidad: string;
  tipo_venta: TipoVenta;
}

export interface Venta {
  id: string;
  tienda_id: string;
  folio: number;
  cajero: string;
  subtotal: number;
  descuento: number;
  total: number;
  estado: 'COMPLETADA' | 'CANCELADA';
  fecha: string;
  cancelada_por: string | null;
  motivo_cancelacion: string | null;
  clientes: { nombre: string } | null;
  venta_pagos: { metodo: string; monto: number; recibido: number | null; cambio_entregado: number | null }[];
  venta_detalle: { id: string; cantidad: number; precio_unitario: number; importe: number; productos: ProductoMin }[];
}

export interface Corte {
  id: string;
  tienda_id: string;
  cajero: string;
  fecha: string;
  fondo_inicial: number;
  ventas_efectivo: number;
  ventas_tarjeta: number;
  ventas_transferencia: number;
  ventas_fiado: number;
  abonos_efectivo: number;
  abonos_otros: number;
  entradas_caja: number;
  retiros_caja: number;
  efectivo_esperado: number;
  efectivo_contado: number;
  diferencia: number;
  num_ventas: number;
  num_canceladas: number;
  ganancia_estimada: number;
  notas: string | null;
}

export interface StockBajo {
  tienda_id: string;
  producto_id: string;
  codigo: string;
  nombre: string;
  tipo_venta: TipoVenta;
  unidad: string;
  stock: number;
  stock_minimo: number;
}

export interface Fiado {
  id: string;
  tienda_id: string;
  nombre: string;
  saldo: number;
  actualizado_en: string;
}

export interface MasVendido {
  producto_id: string;
  codigo: string;
  nombre: string;
  tipo_venta: TipoVenta;
  unidad: string;
  cantidad: number;
  importe: number;
}

export interface Traspaso {
  id: string;
  folio: number;
  tienda_origen_id: string;
  tienda_destino_id: string;
  estado: 'ENVIADO' | 'RECIBIDO' | 'RECIBIDO_CON_DIFERENCIA' | 'CANCELADO';
  enviado_en: string;
  enviado_por: string;
  recibido_en: string | null;
  recibido_por: string | null;
  cancelado_en: string | null;
  cancelado_por: string | null;
  notas: string | null;
  traspaso_detalle: {
    id: string;
    cantidad_enviada: number;
    cantidad_recibida: number | null;
    nota_diferencia: string | null;
    productos: ProductoMin;
  }[];
}

export interface Categoria {
  id: string;
  nombre: string;
}

export interface PrecioTienda {
  tienda_id: string;
  precio_venta: number;
  costo: number;
  stock_minimo: number;
  activo: boolean;
}

export interface Producto {
  id: string;
  codigo: string;
  nombre: string;
  categoria_id: string | null;
  tipo_venta: TipoVenta;
  unidad: string;
  producto_tienda: PrecioTienda[];
  existencias: { tienda_id: string; stock: number }[];
}

/** Error de Supabase → mensaje claro en español (sin detalles técnicos para el dueño). */
export function mensajeDeError(e: unknown): string {
  const err = e as { message?: string; code?: string; status?: number } | null;
  const m = err?.message ?? String(e);
  if (/Failed to fetch|NetworkError|Load failed/i.test(m)) return 'Sin conexión. Revisa el internet del celular.';
  if (err?.code === '23505' && /codigo/.test(m)) return 'Ya existe un producto con ese código.';
  if (err?.code === '23505' && /nombre/.test(m)) return 'Ya existe una categoría con ese nombre.';
  if (err?.code === '42501' || /row-level security|permission denied/i.test(m)) return 'Esta cuenta no tiene permiso para eso.';
  if (/JWT|session|token/i.test(m)) return 'La sesión venció. Vuelve a entrar.';
  return m;
}

function revisar<T>(r: { data: T | null; error: unknown }): T {
  if (r.error) throw r.error;
  return r.data as T;
}

/** Lee todas las páginas (Supabase regresa máximo 1000 renglones por consulta). */
async function todas<T>(consulta: (desde: number, hasta: number) => PromiseLike<{ data: T[] | null; error: unknown }>) {
  const lista: T[] = [];
  const pagina = 1000;
  for (let desde = 0; ; desde += pagina) {
    const filas = revisar(await consulta(desde, desde + pagina - 1));
    lista.push(...filas);
    if (filas.length < pagina) return lista;
  }
}

// ------------------------------------------------------------------ sesión

/** Solo entra el dueño: una cuenta de caja que intente entrar aquí se rechaza. */
export async function rolActual(): Promise<string | null> {
  return revisar(await supabase.rpc('mi_rol')) as string | null;
}

// ------------------------------------------------------------------ tiendas

export async function tiendas(): Promise<Tienda[]> {
  const [ts, ls] = await Promise.all([
    supabase.from('tiendas').select('id,nombre').order('nombre'),
    supabase.from('latidos').select('tienda_id,visto_en,pendientes,zona_horaria,version_caja'),
  ]);
  const latidos = new Map((revisar(ls) ?? []).map((l) => [l.tienda_id, l]));
  return (revisar(ts) ?? []).map((t) => {
    const l = latidos.get(t.id);
    return {
      id: t.id,
      nombre: t.nombre,
      zona: l?.zona_horaria ?? ZONA_DEFAULT,
      vistoEn: l?.visto_en ?? null,
      pendientes: Number(l?.pendientes ?? 0),
      versionCaja: l?.version_caja ?? null,
    };
  });
}

// ------------------------------------------------------------------ consulta

export async function resumenDia(tienda: string, dia: string): Promise<Resumen> {
  return revisar(await supabase.rpc('resumen_dia', { p_tienda: tienda, p_dia: dia })) as Resumen;
}

const PRODUCTO_MIN = 'productos(nombre,codigo,unidad,tipo_venta)';

/** Ventas de un rango de días en cada tienda (cada una con su zona horaria). */
export async function ventas(ts: Tienda[], desde: string, hasta: string): Promise<Venta[]> {
  const listas = await Promise.all(ts.map(async (t) => {
    const [a, b] = rango(desde, hasta, t.zona);
    return todas<Venta>((i, j) => supabase.from('ventas')
      .select(`id,tienda_id,folio,cajero,subtotal,descuento,total,estado,fecha,cancelada_por,motivo_cancelacion,
        clientes(nombre),venta_pagos(metodo,monto,recibido,cambio_entregado),
        venta_detalle(id,cantidad,precio_unitario,importe,${PRODUCTO_MIN})`)
      .eq('tienda_id', t.id).gte('fecha', a).lt('fecha', b)
      .order('fecha', { ascending: false }).range(i, j) as never);
  }));
  return listas.flat().sort((x, y) => y.fecha.localeCompare(x.fecha));
}

export async function cortes(ts: Tienda[], desde: string, hasta: string): Promise<Corte[]> {
  const listas = await Promise.all(ts.map(async (t) => {
    const [a, b] = rango(desde, hasta, t.zona);
    return revisar(await supabase.from('cortes').select('*')
      .eq('tienda_id', t.id).gte('fecha', a).lt('fecha', b).order('fecha', { ascending: false })) as Corte[];
  }));
  return listas.flat().sort((x, y) => y.fecha.localeCompare(x.fecha));
}

export async function stockBajo(ids: string[]): Promise<StockBajo[]> {
  return revisar(await supabase.rpc('stock_bajo', { p_tiendas: ids })) as StockBajo[];
}

export async function fiados(ids: string[]): Promise<Fiado[]> {
  return todas<Fiado>((i, j) => supabase.from('clientes').select('id,tienda_id,nombre,saldo,actualizado_en')
    .in('tienda_id', ids).eq('activo', true).neq('saldo', 0).order('saldo', { ascending: false }).range(i, j) as never);
}

export async function masVendidos(ids: string[], desde: string, hasta: string): Promise<MasVendido[]> {
  const r = await supabase.rpc('mas_vendidos', { p_tiendas: ids, p_desde: desde, p_hasta: hasta, p_limite: 30 });
  return revisar(r) as MasVendido[];
}

export async function traspasos(ids: string[]): Promise<Traspaso[]> {
  const lista = `(${ids.join(',')})`;
  return revisar(await supabase.from('traspasos')
    .select(`*,traspaso_detalle(id,cantidad_enviada,cantidad_recibida,nota_diferencia,${PRODUCTO_MIN})`)
    .or(`tienda_origen_id.in.${lista},tienda_destino_id.in.${lista}`)
    .order('enviado_en', { ascending: false }).limit(100)) as Traspaso[];
}

// ------------------------------------------------------------------ administración

export async function categorias(): Promise<Categoria[]> {
  return revisar(await supabase.from('categorias').select('id,nombre').order('nombre')) as Categoria[];
}

export async function guardarCategoria(c: { id?: string; nombre: string }): Promise<Categoria> {
  const fila = { id: c.id ?? crypto.randomUUID(), nombre: c.nombre.trim(), actualizado_en: new Date().toISOString() };
  revisar(await supabase.from('categorias').upsert(fila, { onConflict: 'id' }));
  return { id: fila.id, nombre: fila.nombre };
}

export async function productos(): Promise<Producto[]> {
  return todas<Producto>((i, j) => supabase.from('productos')
    .select(`id,codigo,nombre,categoria_id,tipo_venta,unidad,
      producto_tienda(tienda_id,precio_venta,costo,stock_minimo,activo),existencias(tienda_id,stock)`)
    .order('nombre').range(i, j) as never);
}

export interface ProductoNuevo {
  id?: string;
  codigo: string;
  nombre: string;
  categoria_id: string | null;
  tipo_venta: TipoVenta;
  unidad: string;
}

/**
 * Alta o cambio del producto (catálogo común) y de sus precios en las tiendas indicadas. La caja lo baja en su
 * siguiente vuelta (máximo 5 min, o "Sincronizar ahora"). Gana el último cambio.
 */
export async function guardarProducto(p: ProductoNuevo, precios: PrecioTienda[]): Promise<string> {
  const ahora = new Date().toISOString();
  const id = p.id ?? crypto.randomUUID();
  revisar(await supabase.from('productos').upsert({
    id, codigo: p.codigo.trim(), nombre: p.nombre.trim(), categoria_id: p.categoria_id,
    tipo_venta: p.tipo_venta, unidad: p.unidad.trim(), actualizado_en: ahora,
  }, { onConflict: 'id' }));
  if (precios.length) {
    revisar(await supabase.from('producto_tienda').upsert(
      precios.map((x) => ({ producto_id: id, ...x, actualizado_en: ahora })),
      { onConflict: 'producto_id,tienda_id' }));
  }
  return id;
}
