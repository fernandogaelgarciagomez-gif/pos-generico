import { useState } from 'react';
import { Estado, nombreTienda, useCarga, useTiendas, zonaDe } from '../comunes';
import { cortes } from '../datos';
import { dinero } from '../formato';
import { fechaHora, hoyEn, sumarDias } from '../fechas';

const PERIODOS = [7, 30, 90];

/** Cortes de caja de los últimos días; la diferencia en rojo si faltó dinero. */
export default function Cortes() {
  const { todas, elegidas } = useTiendas();
  const hoy = hoyEn(elegidas[0]?.zona ?? 'America/Mazatlan');
  const [dias, setDias] = useState(30);
  const [abierto, setAbierto] = useState<string | null>(null);
  const { datos, error, cargando } = useCarga(() => cortes(elegidas, sumarDias(hoy, -(dias - 1)), hoy),
    [elegidas.map((t) => t.id).join(), dias, hoy]);

  return (
    <>
      <div className="herramientas">
        {PERIODOS.map((d) => (
          <button key={d} className={`chip${dias === d ? ' activo' : ''}`} onClick={() => setDias(d)}>
            Últimos {d} días
          </button>
        ))}
      </div>
      <Estado cargando={cargando} error={error} vacio={!!datos && datos.length === 0}>
        No hay cortes en esos días.
      </Estado>
      {!cargando && datos && datos.length > 0 && (
        <ul className="lista">
          {datos.map((c) => {
            const dif = Number(c.diferencia);
            return (
              <li key={c.id}>
                <button className="cabeza" onClick={() => setAbierto(abierto === c.id ? null : c.id)}
                  aria-expanded={abierto === c.id}>
                  <span className="principal">
                    <span className="titulo">{fechaHora(c.fecha, zonaDe(todas, c.tienda_id))}</span>
                    <span className="sec chico">
                      {elegidas.length > 1 ? `${nombreTienda(todas, c.tienda_id)} · ` : ''}{c.cajero} · {c.num_ventas} ventas
                    </span>
                  </span>
                  {dif !== 0 && (
                    <span className={`insignia ${dif < 0 ? 'peligro' : 'aviso'}`}>
                      {dif < 0 ? 'Faltó' : 'Sobró'} {dinero(Math.abs(dif))}
                    </span>
                  )}
                  {dif === 0 && <span className="insignia exito">Cuadró</span>}
                </button>
                {abierto === c.id && (
                  <div className="detalle">
                    <table className="renglones">
                      <tbody>
                        <tr><td>Fondo inicial</td><td className="num">{dinero(c.fondo_inicial)}</td></tr>
                        <tr><td>Ventas en efectivo</td><td className="num">{dinero(c.ventas_efectivo)}</td></tr>
                        <tr><td>Abonos en efectivo</td><td className="num">{dinero(c.abonos_efectivo)}</td></tr>
                        <tr><td>Entradas de dinero</td><td className="num">{dinero(c.entradas_caja)}</td></tr>
                        <tr><td>Gastos y retiros</td><td className="num">−{dinero(c.retiros_caja)}</td></tr>
                        <tr className="total"><td>Esperado</td><td className="num">{dinero(c.efectivo_esperado)}</td></tr>
                        <tr><td>Contado</td><td className="num">{dinero(c.efectivo_contado)}</td></tr>
                        <tr><td>Diferencia</td>
                          <td className={`num ${dif < 0 ? 'peligro' : dif > 0 ? 'aviso' : 'exito'}`}>{dinero(dif)}</td></tr>
                      </tbody>
                    </table>
                    <h3>Otras formas de pago</h3>
                    <table className="renglones">
                      <tbody>
                        <tr><td>Tarjeta</td><td className="num">{dinero(c.ventas_tarjeta)}</td></tr>
                        <tr><td>Transferencia</td><td className="num">{dinero(c.ventas_transferencia)}</td></tr>
                        <tr><td>Fiado</td><td className="num">{dinero(c.ventas_fiado)}</td></tr>
                        <tr><td>Abonos con tarjeta/transferencia</td><td className="num">{dinero(c.abonos_otros)}</td></tr>
                        <tr><td>Ganancia estimada</td><td className="num">{dinero(c.ganancia_estimada)}</td></tr>
                        <tr><td>Canceladas</td><td className="num">{c.num_canceladas}</td></tr>
                      </tbody>
                    </table>
                    {c.notas && <p className="sec chico">Notas: {c.notas}</p>}
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </>
  );
}
