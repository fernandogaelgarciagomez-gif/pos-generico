import { useMemo, useState } from 'react';
import { Dialogo, Estado, useCarga, useTiendas } from '../comunes';
import {
  categorias as leerCategorias, guardarCategoria, guardarProducto, mensajeDeError, productos as leerProductos,
  type Categoria, type PrecioTienda, type Producto, type Tienda,
} from '../datos';
import {
  cantidad, cantidadParaCampo, dinero, dineroParaCampo, ETIQUETA_TIPO, leerCantidad, leerDinero, UNIDAD_DEFAULT,
  type TipoVenta,
} from '../formato';

const POR_PAGINA = 60;

/** Catálogo común + precio/costo/mínimo por tienda. Lo que se guarda aquí lo baja cada caja al sincronizar. */
export default function Productos() {
  const { todas, elegidas } = useTiendas();
  const [buscar, setBuscar] = useState('');
  const [verInactivos, setVerInactivos] = useState(false);
  const [limite, setLimite] = useState(POR_PAGINA);
  const [editando, setEditando] = useState<Producto | 'nuevo' | null>(null);
  const [aviso, setAviso] = useState<string | null>(null);
  const { datos, error, cargando, recargar } = useCarga(
    () => Promise.all([leerProductos(), leerCategorias()]), []);

  const [lista, cats] = datos ?? [[], []];
  const filtrados = useMemo(() => {
    const t = buscar.trim().toLowerCase();
    return lista.filter((p) => {
      if (t && !p.nombre.toLowerCase().includes(t) && !p.codigo.toLowerCase().includes(t)) return false;
      const activoEnAlguna = elegidas.some((e) => p.producto_tienda.find((x) => x.tienda_id === e.id)?.activo);
      return verInactivos ? !activoEnAlguna : activoEnAlguna;
    });
  }, [lista, buscar, verInactivos, elegidas]);

  return (
    <>
      <div className="herramientas">
        <input className="crece" type="search" placeholder="Buscar por nombre o código" value={buscar}
          onChange={(e) => { setBuscar(e.target.value); setLimite(POR_PAGINA); }} aria-label="Buscar producto" />
        <button className="boton" onClick={() => setEditando('nuevo')}>+ Nuevo producto</button>
      </div>
      <div className="herramientas">
        <button className={`chip${!verInactivos ? ' activo' : ''}`} onClick={() => setVerInactivos(false)}>Activos</button>
        <button className={`chip${verInactivos ? ' activo' : ''}`} onClick={() => setVerInactivos(true)}>
          Inactivos o sin precio</button>
      </div>
      {aviso && <div className="mensaje ok" role="status">{aviso}</div>}
      <Estado cargando={cargando && !datos} error={error} vacio={!!datos && filtrados.length === 0}>
        {buscar ? 'Ningún producto coincide.' : 'No hay productos aquí.'}
      </Estado>
      {datos && filtrados.length > 0 && (
        <>
          <p className="sec chico">{filtrados.length} productos</p>
          <ul className="lista">
            {filtrados.slice(0, limite).map((p) => (
              <li key={p.id}>
                <button className="cabeza" onClick={() => setEditando(p)}>
                  <span className="principal">
                    <span className="titulo">{p.nombre}</span>
                    <span className="sec chico">{p.codigo} · {cats.find((c) => c.id === p.categoria_id)?.nombre ?? 'Sin categoría'}</span>
                  </span>
                  <span className="num chico">
                    {elegidas.map((t) => {
                      const pt = p.producto_tienda.find((x) => x.tienda_id === t.id);
                      const ex = p.existencias.find((x) => x.tienda_id === t.id);
                      return (
                        <div key={t.id}>
                          {elegidas.length > 1 && <span className="sec">{t.nombre}: </span>}
                          {pt?.activo ? dinero(pt.precio_venta) : <span className="sec">no se vende</span>}
                          {ex && <span className="sec"> · {cantidad(ex.stock, p.tipo_venta, p.unidad)}</span>}
                        </div>
                      );
                    })}
                  </span>
                </button>
              </li>
            ))}
          </ul>
          {filtrados.length > limite && (
            <button className="boton secundario" style={{ width: '100%' }} onClick={() => setLimite(limite + POR_PAGINA)}>
              Ver más ({filtrados.length - limite} restantes)
            </button>
          )}
        </>
      )}
      {editando && (
        <EditorProducto producto={editando === 'nuevo' ? null : editando} tiendas={todas} categorias={cats}
          codigosUsados={lista} onCerrar={() => setEditando(null)}
          onGuardado={(nombre) => {
            setEditando(null);
            setAviso(`Guardado: ${nombre}. Las cajas lo reciben en su siguiente sincronización (máximo 5 min).`);
            recargar();
          }} />
      )}
    </>
  );
}

interface CamposTienda { vende: boolean; precio: string; costo: string; minimo: string; }

function EditorProducto({ producto, tiendas, categorias, codigosUsados, onCerrar, onGuardado }: {
  producto: Producto | null; tiendas: Tienda[]; categorias: Categoria[]; codigosUsados: Producto[];
  onCerrar: () => void; onGuardado: (nombre: string) => void;
}) {
  const [codigo, setCodigo] = useState(producto?.codigo ?? '');
  const [nombre, setNombre] = useState(producto?.nombre ?? '');
  const [tipo, setTipo] = useState<TipoVenta>(producto?.tipo_venta ?? 'PIEZA');
  const [unidad, setUnidad] = useState(producto?.unidad ?? 'pza');
  const [categoria, setCategoria] = useState<string>(producto?.categoria_id ?? '');
  const [cats, setCats] = useState(categorias);
  const [catNueva, setCatNueva] = useState<string | null>(null);
  const [porTienda, setPorTienda] = useState<Record<string, CamposTienda>>(() => Object.fromEntries(tiendas.map((t) => {
    const pt = producto?.producto_tienda.find((x) => x.tienda_id === t.id);
    return [t.id, {
      vende: pt ? pt.activo : producto == null,
      precio: pt ? dineroParaCampo(Number(pt.precio_venta)) : '',
      costo: pt ? dineroParaCampo(Number(pt.costo)) : '',
      minimo: pt ? cantidadParaCampo(Number(pt.stock_minimo)) : '5',
    }];
  })));
  const [error, setError] = useState<string | null>(null);
  const [confirmar, setConfirmar] = useState<string | null>(null);
  const [guardando, setGuardando] = useState(false);

  const cambiarTienda = (id: string, c: Partial<CamposTienda>) =>
    setPorTienda((x) => ({ ...x, [id]: { ...x[id], ...c } }));

  async function crearCategoria() {
    const n = (catNueva ?? '').trim();
    if (!n) return;
    const existente = cats.find((c) => c.nombre.toLowerCase() === n.toLowerCase());
    if (existente) { setCategoria(existente.id); setCatNueva(null); return; }
    try {
      const c = await guardarCategoria({ nombre: n });
      setCats([...cats, c].sort((a, b) => a.nombre.localeCompare(b.nombre)));
      setCategoria(c.id);
      setCatNueva(null);
    } catch (e) {
      setError(mensajeDeError(e));
    }
  }

  /** Revisa todo; regresa los precios a guardar o un error. Avisos (no bloquean) van a "confirmar". */
  function revisar(): { precios: PrecioTienda[]; avisos: string[] } | string {
    if (!codigo.trim()) return 'Escribe el código (de barras o una clave).';
    if (!nombre.trim()) return 'Escribe el nombre del producto.';
    if (!unidad.trim()) return 'Escribe la unidad.';
    const otro = codigosUsados.find((p) => p.codigo.trim() === codigo.trim() && p.id !== producto?.id);
    if (otro) return `El código ${codigo.trim()} ya es de "${otro.nombre}".`;
    const precios: PrecioTienda[] = [];
    const avisos: string[] = [];
    for (const t of tiendas) {
      const c = porTienda[t.id];
      const yaTenia = producto?.producto_tienda.some((x) => x.tienda_id === t.id);
      if (!c.vende && !yaTenia) continue;
      const precio = leerDinero(c.precio || '0');
      const costo = leerDinero(c.costo || '0');
      const minimo = leerCantidad(c.minimo || '0', tipo);
      if (precio == null) return `${t.nombre}: el precio no es válido (ejemplo: 18.50).`;
      if (costo == null) return `${t.nombre}: el costo no es válido (ejemplo: 12.00).`;
      if (minimo == null) return `${t.nombre}: el mínimo no es válido${tipo === 'PIEZA' ? ' (piezas enteras)' : ''}.`;
      if (c.vende && precio <= 0) return `${t.nombre}: pon el precio de venta (o quita "Se vende aquí").`;
      if (c.vende && costo > precio) avisos.push(`En ${t.nombre} el costo (${dinero(costo)}) es mayor que el precio (${dinero(precio)}).`);
      if (c.vende && costo === 0) avisos.push(`En ${t.nombre} el costo está en $0: la ganancia saldrá inflada.`);
      precios.push({ tienda_id: t.id, precio_venta: precio, costo, stock_minimo: minimo, activo: c.vende });
    }
    if (!precios.some((p) => p.activo) && !producto) avisos.push('No se venderá en ninguna tienda todavía.');
    return { precios, avisos };
  }

  async function guardar(conAvisos = false) {
    setError(null);
    const r = revisar();
    if (typeof r === 'string') { setError(r); return; }
    if (r.avisos.length && !conAvisos) { setConfirmar(r.avisos.join('\n')); return; }
    setConfirmar(null);
    setGuardando(true);
    try {
      await guardarProducto({
        id: producto?.id, codigo, nombre, categoria_id: categoria || null, tipo_venta: tipo, unidad,
      }, r.precios);
      onGuardado(nombre.trim());
    } catch (e) {
      setError(mensajeDeError(e));
    } finally {
      setGuardando(false);
    }
  }

  return (
    <Dialogo titulo={producto ? 'Editar producto' : 'Nuevo producto'} onCerrar={onCerrar}>
      {error && <div className="mensaje error" role="alert">{error}</div>}
      <label className="campo"><span>Código</span>
        <input type="text" value={codigo} onChange={(e) => setCodigo(e.target.value)} autoFocus={!producto}
          inputMode="text" autoComplete="off" /></label>
      <label className="campo"><span>Nombre</span>
        <input type="text" value={nombre} onChange={(e) => setNombre(e.target.value)} autoComplete="off" /></label>
      <label className="campo"><span>Categoría</span>
        {catNueva == null ? (
          <div style={{ display: 'flex', gap: 8 }}>
            <select value={categoria} onChange={(e) => setCategoria(e.target.value)}>
              <option value="">Sin categoría</option>
              {cats.map((c) => <option key={c.id} value={c.id}>{c.nombre}</option>)}
            </select>
            <button type="button" className="boton secundario" onClick={() => setCatNueva('')}>+ Nueva</button>
          </div>
        ) : (
          <div style={{ display: 'flex', gap: 8 }}>
            <input type="text" value={catNueva} onChange={(e) => setCatNueva(e.target.value)} placeholder="Nombre"
              autoFocus onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); crearCategoria(); } }} />
            <button type="button" className="boton" onClick={crearCategoria}>Agregar</button>
            <button type="button" className="boton secundario" onClick={() => setCatNueva(null)}>✕</button>
          </div>
        )}
      </label>
      <div className="fila-campos">
        <label className="campo"><span>Se vende por</span>
          <select value={tipo} disabled={!!producto} onChange={(e) => {
            const t = e.target.value as TipoVenta;
            setTipo(t);
            setUnidad(UNIDAD_DEFAULT[t]);
          }}>
            {(Object.keys(ETIQUETA_TIPO) as TipoVenta[]).map((t) => <option key={t} value={t}>{ETIQUETA_TIPO[t]}</option>)}
          </select></label>
        <label className="campo"><span>Unidad</span>
          <input type="text" value={unidad} onChange={(e) => setUnidad(e.target.value)} /></label>
      </div>
      {producto && <p className="sec chico" style={{ marginTop: -4 }}>
        "Se vende por" no se cambia en un producto que ya existe (las ventas pasadas usan esa medida).</p>}

      {tiendas.map((t) => {
        const c = porTienda[t.id];
        const ex = producto?.existencias.find((x) => x.tienda_id === t.id);
        return (
          <div key={t.id} className="tarjeta" style={{ background: 'var(--superficie)' }}>
            <label className="casilla">
              <input type="checkbox" checked={c.vende} onChange={(e) => cambiarTienda(t.id, { vende: e.target.checked })} />
              <strong>Se vende en {t.nombre}</strong>
              {ex && <span className="sec chico" style={{ marginLeft: 'auto' }}>
                hay {cantidad(ex.stock, tipo, unidad)}</span>}
            </label>
            {c.vende && (
              <div className="fila-campos">
                <label className="campo"><span>Precio de venta</span>
                  <input inputMode="decimal" value={c.precio} placeholder="0.00"
                    onChange={(e) => cambiarTienda(t.id, { precio: e.target.value })} /></label>
                <label className="campo"><span>Costo</span>
                  <input inputMode="decimal" value={c.costo} placeholder="0.00"
                    onChange={(e) => cambiarTienda(t.id, { costo: e.target.value })} /></label>
                <label className="campo"><span>Mínimo ({unidad || UNIDAD_DEFAULT[tipo]})</span>
                  <input inputMode={tipo === 'PIEZA' ? 'numeric' : 'decimal'} value={c.minimo}
                    onChange={(e) => cambiarTienda(t.id, { minimo: e.target.value })} /></label>
              </div>
            )}
          </div>
        );
      })}
      <p className="sec chico">La existencia (stock) solo cambia en la caja: entradas de mercancía, ventas y ajustes.</p>

      {confirmar && (
        <div className="mensaje aviso" role="alert">
          <div style={{ whiteSpace: 'pre-line' }}>{confirmar}</div>
          <div className="acciones">
            <button className="boton secundario" onClick={() => setConfirmar(null)}>Corregir</button>
            <button className="boton" onClick={() => guardar(true)} disabled={guardando}>Guardar así</button>
          </div>
        </div>
      )}
      <div className="acciones">
        <button className="boton secundario" onClick={onCerrar}>Cerrar</button>
        <button className="boton" onClick={() => guardar()} disabled={guardando || !!confirmar}>
          {guardando ? 'Guardando…' : 'Guardar'}</button>
      </div>
    </Dialogo>
  );
}
