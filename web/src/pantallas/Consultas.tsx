// Pantallas de consulta pequeñas: más vendidos, stock bajo, fiados y traspasos.
import { useState } from 'react';
import { Estado, nombreTienda, useCarga, useTiendas, zonaDe } from '../comunes';
import { fiados, masVendidos, stockBajo, traspasos, type Traspaso } from '../datos';
import { cantidad, dinero } from '../formato';
import { fechaHora, haceCuanto, hoyEn, sumarDias } from '../fechas';

const PERIODOS = [
  { clave: 'dia', texto: 'Hoy', dias: 1 },
  { clave: 'semana', texto: '7 días', dias: 7 },
  { clave: 'mes', texto: '30 días', dias: 30 },
] as const;

export function MasVendidos() {
  const { elegidas } = useTiendas();
  const hoy = hoyEn(elegidas[0]?.zona ?? 'America/Mazatlan');
  const [periodo, setPeriodo] = useState<(typeof PERIODOS)[number]>(PERIODOS[1]);
  const ids = elegidas.map((t) => t.id);
  const { datos, error, cargando } = useCarga(() => masVendidos(ids, sumarDias(hoy, -(periodo.dias - 1)), hoy),
    [ids.join(), periodo.clave, hoy]);
  const max = datos?.length ? Math.max(...datos.map((x) => Number(x.importe))) : 1;

  return (
    <>
      <div className="herramientas">
        {PERIODOS.map((p) => (
          <button key={p.clave} className={`chip${periodo.clave === p.clave ? ' activo' : ''}`}
            onClick={() => setPeriodo(p)}>{p.texto}</button>
        ))}
      </div>
      <Estado cargando={cargando} error={error} vacio={!!datos && datos.length === 0}>Sin ventas en esos días.</Estado>
      {!cargando && datos && datos.length > 0 && (
        <div className="tarjeta">
          <table className="renglones">
            <thead><tr><th>#</th><th>Producto</th><th className="num">Vendido</th></tr></thead>
            <tbody>
              {datos.map((x, i) => (
                <tr key={x.producto_id}>
                  <td className="sec">{i + 1}</td>
                  <td>{x.nombre}<br />
                    <span className="sec chico">{cantidad(x.cantidad, x.tipo_venta, x.unidad)}</span>
                    <div style={{ height: 4, marginTop: 4, borderRadius: 2, background: 'var(--boton-hover)',
                      width: `${(Number(x.importe) / max) * 100}%` }} />
                  </td>
                  <td className="num">{dinero(x.importe)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}

export function StockBajo() {
  const { todas, elegidas } = useTiendas();
  const ids = elegidas.map((t) => t.id);
  const { datos, error, cargando } = useCarga(() => stockBajo(ids), [ids.join()]);
  return (
    <>
      <p className="sec chico">Productos activos con existencia igual o menor a su mínimo.</p>
      <Estado cargando={cargando} error={error} vacio={!!datos && datos.length === 0}>
        Nada por debajo del mínimo. 👍
      </Estado>
      {!cargando && datos && datos.length > 0 && (
        <div className="tarjeta">
          <table className="renglones">
            <thead><tr><th>Producto</th><th className="num">Hay</th><th className="num">Mínimo</th></tr></thead>
            <tbody>
              {datos.map((x) => (
                <tr key={`${x.tienda_id}-${x.producto_id}`}>
                  <td>{x.nombre}<br /><span className="sec chico">
                    {elegidas.length > 1 ? `${nombreTienda(todas, x.tienda_id)} · ` : ''}{x.codigo}</span></td>
                  <td className={`num ${Number(x.stock) <= 0 ? 'peligro' : 'aviso'}`}>
                    {cantidad(x.stock, x.tipo_venta, x.unidad)}</td>
                  <td className="num sec">{cantidad(x.stock_minimo, x.tipo_venta, x.unidad)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}

export function Fiados() {
  const { todas, elegidas } = useTiendas();
  const ids = elegidas.map((t) => t.id);
  const { datos, error, cargando } = useCarga(() => fiados(ids), [ids.join()]);
  const deben = datos?.filter((c) => Number(c.saldo) > 0) ?? [];
  const aFavor = datos?.filter((c) => Number(c.saldo) < 0) ?? [];
  return (
    <>
      <Estado cargando={cargando} error={error} vacio={!!datos && datos.length === 0}>Nadie debe nada.</Estado>
      {!cargando && datos && datos.length > 0 && (
        <>
          <div className="cifras">
            <div className="cifra"><div className="titulo">Te deben</div>
              <div className="valor">{dinero(deben.reduce((s, c) => s + Number(c.saldo), 0))}</div>
              <div className="nota">{deben.length} clientes</div></div>
            {aFavor.length > 0 && (
              <div className="cifra"><div className="titulo">Saldo a favor de clientes</div>
                <div className="valor">{dinero(-aFavor.reduce((s, c) => s + Number(c.saldo), 0))}</div>
                <div className="nota">{aFavor.length} clientes</div></div>
            )}
          </div>
          <div className="tarjeta">
            <table className="renglones">
              <thead><tr><th>Cliente</th><th className="num">Saldo</th></tr></thead>
              <tbody>
                {datos.map((c) => (
                  <tr key={c.id}>
                    <td>{c.nombre}<br /><span className="sec chico">
                      {elegidas.length > 1 ? `${nombreTienda(todas, c.tienda_id)} · ` : ''}
                      último movimiento {haceCuanto(c.actualizado_en)}</span></td>
                    <td className={`num ${Number(c.saldo) < 0 ? 'exito' : ''}`}>
                      {Number(c.saldo) < 0 ? `a favor ${dinero(-Number(c.saldo))}` : dinero(c.saldo)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <p className="sec chico">Por privacidad, a la nube solo sube el nombre del cliente (sin teléfono ni notas).</p>
        </>
      )}
    </>
  );
}

const ESTADO_TRASPASO: Record<Traspaso['estado'], [string, string]> = {
  ENVIADO: ['En camino', 'aviso'],
  RECIBIDO: ['Recibido', 'exito'],
  RECIBIDO_CON_DIFERENCIA: ['Recibido con diferencia', 'peligro'],
  CANCELADO: ['Cancelado', 'neutra'],
};

export function Traspasos() {
  const { todas, elegidas } = useTiendas();
  const ids = elegidas.map((t) => t.id);
  const [abierto, setAbierto] = useState<string | null>(null);
  const { datos, error, cargando } = useCarga(() => traspasos(ids), [ids.join()]);
  const pendientes = datos?.filter((t) => t.estado === 'ENVIADO') ?? [];
  const historial = datos?.filter((t) => t.estado !== 'ENVIADO') ?? [];

  const lista = (ts: Traspaso[]) => (
    <ul className="lista">
      {ts.map((t) => {
        const [texto, clase] = ESTADO_TRASPASO[t.estado];
        const zona = zonaDe(todas, t.tienda_origen_id);
        return (
          <li key={t.id}>
            <button className="cabeza" onClick={() => setAbierto(abierto === t.id ? null : t.id)}
              aria-expanded={abierto === t.id}>
              <span className="principal">
                <span className="titulo">
                  {nombreTienda(todas, t.tienda_origen_id)} → {nombreTienda(todas, t.tienda_destino_id)} · #{t.folio}
                </span>
                <span className="sec chico">{fechaHora(t.enviado_en, zona)} · {t.enviado_por} ·{' '}
                  {t.traspaso_detalle.length} productos</span>
              </span>
              <span className={`insignia ${clase}`}>{texto}</span>
            </button>
            {abierto === t.id && (
              <div className="detalle">
                <table className="renglones">
                  <thead><tr><th>Producto</th><th className="num">Enviado</th><th className="num">Llegó</th></tr></thead>
                  <tbody>
                    {t.traspaso_detalle.map((d) => {
                      const dif = d.cantidad_recibida != null && Number(d.cantidad_recibida) !== Number(d.cantidad_enviada);
                      return (
                        <tr key={d.id}>
                          <td>{d.productos.nombre}{d.nota_diferencia &&
                            <><br /><span className="peligro chico">{d.nota_diferencia}</span></>}</td>
                          <td className="num">{cantidad(d.cantidad_enviada, d.productos.tipo_venta, d.productos.unidad)}</td>
                          <td className={`num${dif ? ' peligro' : ''}`}>
                            {d.cantidad_recibida == null ? '—'
                              : cantidad(d.cantidad_recibida, d.productos.tipo_venta, d.productos.unidad)}</td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
                {t.recibido_en && <p className="sec chico">Recibió {t.recibido_por} el {fechaHora(t.recibido_en, zona)}</p>}
                {t.cancelado_en && <p className="sec chico">Canceló {t.cancelado_por} el {fechaHora(t.cancelado_en, zona)}</p>}
                {t.notas && <p className="sec chico">Notas: {t.notas}</p>}
              </div>
            )}
          </li>
        );
      })}
    </ul>
  );

  return (
    <>
      <Estado cargando={cargando} error={error} vacio={!!datos && datos.length === 0}>
        Todavía no hay traspasos. Se hacen desde la caja (Traspasos).
      </Estado>
      {!cargando && datos && datos.length > 0 && (
        <>
          <h3>En camino ({pendientes.length})</h3>
          {pendientes.length ? lista(pendientes) : <p className="sec chico">Ninguno.</p>}
          <h3>Historial</h3>
          {historial.length ? lista(historial) : <p className="sec chico">Ninguno.</p>}
        </>
      )}
    </>
  );
}
