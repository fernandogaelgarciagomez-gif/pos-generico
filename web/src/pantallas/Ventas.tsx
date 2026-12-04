import { useState } from 'react';
import { Estado, SelectorDia, nombreTienda, useCarga, useTiendas, zonaDe } from '../comunes';
import { ventas } from '../datos';
import { cantidad, dinero } from '../formato';
import { hora, hoyEn } from '../fechas';

const METODO: Record<string, string> = {
  EFECTIVO: 'Efectivo', TARJETA: 'Tarjeta', TRANSFERENCIA: 'Transferencia', FIADO: 'Fiado',
};

/** Ventas de un día con su detalle (toca una venta para verla). */
export default function Ventas() {
  const { todas, elegidas } = useTiendas();
  const hoy = hoyEn(elegidas[0]?.zona ?? 'America/Mazatlan');
  const [dia, setDia] = useState(hoy);
  const [abierta, setAbierta] = useState<string | null>(null);
  const { datos, error, cargando } = useCarga(() => ventas(elegidas, dia, dia),
    [elegidas.map((t) => t.id).join(), dia]);
  const varias = elegidas.length > 1;

  return (
    <>
      <SelectorDia dia={dia} onCambio={setDia} hoy={hoy} />
      <Estado cargando={cargando} error={error} vacio={!!datos && datos.length === 0}>Sin ventas ese día.</Estado>
      {!cargando && datos && datos.length > 0 && (
        <>
          <p className="sec chico">{datos.filter((v) => v.estado === 'COMPLETADA').length} ventas ·{' '}
            {dinero(datos.filter((v) => v.estado === 'COMPLETADA').reduce((s, v) => s + Number(v.total), 0))}</p>
          <ul className="lista">
            {datos.map((v) => {
              const zona = zonaDe(todas, v.tienda_id);
              const cancelada = v.estado === 'CANCELADA';
              return (
                <li key={v.id}>
                  <button className="cabeza" onClick={() => setAbierta(abierta === v.id ? null : v.id)}
                    aria-expanded={abierta === v.id}>
                    <span className="principal">
                      <span className="titulo">
                        Folio {v.folio} · {hora(v.fecha, zona)}{varias ? ` · ${nombreTienda(todas, v.tienda_id)}` : ''}
                      </span>
                      <span className="sec chico">
                        {v.cajero} · {v.venta_pagos.map((p) => METODO[p.metodo] ?? p.metodo).join(' + ')}
                        {v.clientes ? ` · ${v.clientes.nombre}` : ''}
                      </span>
                    </span>
                    {cancelada && <span className="insignia peligro">Cancelada</span>}
                    <span className={`num${cancelada ? ' tachado sec' : ''}`}>{dinero(v.total)}</span>
                  </button>
                  {abierta === v.id && (
                    <div className="detalle">
                      <table className="renglones">
                        <tbody>
                          {v.venta_detalle.map((d) => (
                            <tr key={d.id}>
                              <td>{d.productos.nombre}<br />
                                <span className="sec chico">
                                  {cantidad(d.cantidad, d.productos.tipo_venta, d.productos.unidad)} × {dinero(d.precio_unitario)}
                                </span></td>
                              <td className="num">{dinero(d.importe)}</td>
                            </tr>
                          ))}
                          {Number(v.descuento) > 0 && (
                            <tr><td>Descuento</td><td className="num">−{dinero(v.descuento)}</td></tr>
                          )}
                          <tr className="total"><td>Total</td><td className="num">{dinero(v.total)}</td></tr>
                          {v.venta_pagos.map((p, i) => (
                            <tr key={i}>
                              <td className="sec">{METODO[p.metodo] ?? p.metodo}
                                {p.recibido != null ? ` (recibido ${dinero(p.recibido)}, cambio ${dinero(p.cambio_entregado)})` : ''}
                              </td>
                              <td className="num sec">{dinero(p.monto)}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                      {cancelada && (
                        <p className="peligro chico">Cancelada por {v.cancelada_por ?? '¿?'}
                          {v.motivo_cancelacion ? `: ${v.motivo_cancelacion}` : ''}</p>
                      )}
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        </>
      )}
    </>
  );
}
