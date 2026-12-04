import { useEffect, useState } from 'react';
import { Cifra, Estado, SelectorDia, useCarga, useTiendas } from '../comunes';
import { resumenDia, type Resumen } from '../datos';
import { dinero } from '../formato';
import { hoyEn } from '../fechas';

const CAMPOS_SUMABLES: (keyof Resumen)[] = ['fondo', 'num_ventas', 'total', 'descuentos', 'num_canceladas',
  'monto_canceladas', 'ventas_efectivo', 'ventas_tarjeta', 'ventas_transferencia', 'ventas_fiado', 'abonos_efectivo',
  'abonos_otros', 'entradas', 'retiros', 'efectivo_esperado', 'ganancia'];

function sumar(lista: Resumen[]): Resumen {
  const r = { ...lista[0], por_hora: new Array(24).fill(0) } as Resumen;
  for (const k of CAMPOS_SUMABLES) (r as unknown as Record<string, number>)[k] = 0;
  for (const x of lista) {
    for (const k of CAMPOS_SUMABLES) (r as unknown as Record<string, number>)[k] += Number(x[k]);
    x.por_hora.forEach((v, i) => { r.por_hora[i] += Number(v); });
  }
  return r;
}

/** "Hoy": mismas cifras que el Resumen del día de la caja, por tienda o de las dos juntas. */
export default function Hoy() {
  const { elegidas } = useTiendas();
  const zona = elegidas[0]?.zona ?? 'America/Mazatlan';
  const hoy = hoyEn(zona);
  const [dia, setDia] = useState(hoy);

  const { datos, error, cargando, recargar } = useCarga(
    () => Promise.all(elegidas.map((t) => resumenDia(t.id, dia))),
    [elegidas.map((t) => t.id).join(), dia]);

  // Hoy se vuelve a pedir solo cada minuto (las cajas suben cada 5 min).
  useEffect(() => {
    if (dia !== hoy) return;
    const id = window.setInterval(recargar, 60000);
    return () => window.clearInterval(id);
  }, [dia, hoy, recargar]);

  const r = datos && datos.length ? sumar(datos) : null;
  const ticket = r && r.num_ventas ? Math.round(r.total / r.num_ventas) : 0;
  const maxHora = r ? Math.max(1, ...r.por_hora) : 1;

  return (
    <>
      <SelectorDia dia={dia} onCambio={setDia} hoy={hoy} />
      <Estado cargando={cargando && !datos} error={error} />
      {r && (
        <>
          <div className="cifras">
            <Cifra titulo="Vendido" valor={dinero(r.total)} grande
              nota={r.descuentos ? `con ${dinero(r.descuentos)} de descuentos` : undefined} />
            <Cifra titulo="Ventas" valor={String(r.num_ventas)}
              nota={r.num_ventas ? `ticket promedio ${dinero(ticket)}` : undefined} />
            <Cifra titulo="Ganancia estimada" valor={dinero(r.ganancia)} />
            <Cifra titulo="Efectivo en caja" valor={dinero(r.efectivo_esperado)} nota="lo que debería haber" />
            <Cifra titulo="Gastos (retiros)" valor={dinero(r.retiros)} />
            <Cifra titulo="Canceladas" valor={String(r.num_canceladas)}
              nota={r.num_canceladas ? dinero(r.monto_canceladas) : undefined} />
          </div>

          {datos!.length > 1 && (
            <div className="tarjeta">
              <h3 style={{ marginTop: 0 }}>Por tienda</h3>
              <table className="renglones">
                <thead><tr><th>Tienda</th><th className="num">Vendido</th><th className="num">Ventas</th>
                  <th className="num">Efectivo</th></tr></thead>
                <tbody>
                  {datos!.map((x, i) => (
                    <tr key={x.tienda_id}>
                      <td>{elegidas[i].nombre}</td>
                      <td className="num">{dinero(x.total)}</td>
                      <td className="num">{x.num_ventas}</td>
                      <td className="num">{dinero(x.efectivo_esperado)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          <div className="tarjeta">
            <h3 style={{ marginTop: 0 }}>Cobrado por forma de pago</h3>
            <table className="renglones">
              <tbody>
                <tr><td>Efectivo</td><td className="num">{dinero(r.ventas_efectivo)}</td></tr>
                <tr><td>Tarjeta</td><td className="num">{dinero(r.ventas_tarjeta)}</td></tr>
                <tr><td>Transferencia</td><td className="num">{dinero(r.ventas_transferencia)}</td></tr>
                <tr><td>Fiado</td><td className="num">{dinero(r.ventas_fiado)}</td></tr>
              </tbody>
            </table>
          </div>

          <div className="tarjeta">
            <h3 style={{ marginTop: 0 }}>Efectivo en caja</h3>
            <table className="renglones">
              <tbody>
                <tr><td>Fondo inicial</td><td className="num">{dinero(r.fondo)}</td></tr>
                <tr><td>+ Ventas en efectivo</td><td className="num">{dinero(r.ventas_efectivo)}</td></tr>
                <tr><td>+ Abonos en efectivo</td><td className="num">{dinero(r.abonos_efectivo)}</td></tr>
                <tr><td>+ Entradas de dinero</td><td className="num">{dinero(r.entradas)}</td></tr>
                <tr><td>− Gastos y retiros</td><td className="num">{dinero(r.retiros)}</td></tr>
                <tr className="total"><td>Debería haber</td><td className="num">{dinero(r.efectivo_esperado)}</td></tr>
              </tbody>
            </table>
            {r.abonos_otros > 0 && (
              <p className="sec chico">Abonos con tarjeta o transferencia: {dinero(r.abonos_otros)}</p>
            )}
          </div>

          <div className="tarjeta">
            <h3 style={{ marginTop: 0 }}>Ventas por hora</h3>
            <div className="horas" aria-hidden="true">
              {r.por_hora.map((v, h) => (
                <div key={h} style={{ height: `${(v / maxHora) * 100}%` }} title={`${h}:00 — ${dinero(v)}`} />
              ))}
            </div>
            <div className="horas-eje"><span>0 h</span><span>6 h</span><span>12 h</span><span>18 h</span><span>23 h</span></div>
          </div>
        </>
      )}
    </>
  );
}
