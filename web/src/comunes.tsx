import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { mensajeDeError, type Tienda } from './datos';
import { diaLargo, sumarDias } from './fechas';

/** Tiendas que existen y las elegidas arriba ("Centro", "Norte" o "Ambas"). */
export interface Contexto {
  todas: Tienda[];
  elegidas: Tienda[];
  /** Cambia cada vez que el dueño pulsa "Actualizar": las pantallas vuelven a pedir sus datos. */
  vuelta: number;
}
export const ContextoTiendas = createContext<Contexto>({ todas: [], elegidas: [], vuelta: 0 });
export const useTiendas = () => useContext(ContextoTiendas);

export function nombreTienda(todas: Tienda[], id: string): string {
  return todas.find((t) => t.id === id)?.nombre ?? '¿?';
}

export function zonaDe(todas: Tienda[], id: string): string {
  return todas.find((t) => t.id === id)?.zona ?? 'America/Mazatlan';
}

/** Carga datos y vuelve a cargarlos cuando cambian las dependencias o se pulsa "Actualizar". */
export function useCarga<T>(cargar: () => Promise<T>, deps: unknown[]) {
  const { vuelta } = useTiendas();
  const [datos, setDatos] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [cargando, setCargando] = useState(true);
  const turno = useRef(0);

  const recargar = useCallback(() => {
    const mio = ++turno.current;
    setCargando(true);
    setError(null);
    cargar()
      .then((d) => { if (mio === turno.current) setDatos(d); })
      .catch((e) => { if (mio === turno.current) setError(mensajeDeError(e)); })
      .finally(() => { if (mio === turno.current) setCargando(false); });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, vuelta]);

  useEffect(recargar, [recargar]);
  return { datos, error, cargando, recargar };
}

export function Estado({ cargando, error, vacio, children }: {
  cargando: boolean; error: string | null; vacio?: boolean; children?: ReactNode;
}) {
  if (error) return <div className="mensaje error" role="alert">{error}</div>;
  if (cargando) return <p className="vacio">Cargando…</p>;
  if (vacio) return <p className="vacio">{children ?? 'No hay nada que mostrar.'}</p>;
  return null;
}

/** ← día → con botones visibles y calendario. */
export function SelectorDia({ dia, onCambio, hoy }: { dia: string; onCambio: (d: string) => void; hoy: string }) {
  return (
    <div>
      <div className="selector-dia">
        <button className="boton secundario" onClick={() => onCambio(sumarDias(dia, -1))} aria-label="Día anterior">◀</button>
        <input type="date" value={dia} max={hoy} onChange={(e) => e.target.value && onCambio(e.target.value)}
          aria-label="Día" />
        <button className="boton secundario" onClick={() => onCambio(sumarDias(dia, 1))} disabled={dia >= hoy}
          aria-label="Día siguiente">▶</button>
        {dia !== hoy && <button className="boton secundario" onClick={() => onCambio(hoy)}>Hoy</button>}
      </div>
      <p className="sec chico" style={{ marginTop: -6 }}>{dia === hoy ? 'Hoy, ' : ''}{diaLargo(dia)}</p>
    </div>
  );
}

/** Ventana encima de la pantalla; se cierra con Esc, con "Cerrar" o tocando afuera. */
export function Dialogo({ titulo, onCerrar, children }: { titulo: string; onCerrar: () => void; children: ReactNode }) {
  useEffect(() => {
    const tecla = (e: KeyboardEvent) => { if (e.key === 'Escape') onCerrar(); };
    window.addEventListener('keydown', tecla);
    return () => window.removeEventListener('keydown', tecla);
  }, [onCerrar]);
  return (
    <div className="velo" onMouseDown={(e) => { if (e.target === e.currentTarget) onCerrar(); }}>
      <div className="dialogo" role="dialog" aria-modal="true" aria-label={titulo}>
        <h2>{titulo}</h2>
        {children}
      </div>
    </div>
  );
}

export function Cifra({ titulo, valor, nota, grande }: { titulo: string; valor: string; nota?: string; grande?: boolean }) {
  return (
    <div className="cifra">
      <div className="titulo">{titulo}</div>
      <div className={`valor${grande ? ' grande' : ''}`}>{valor}</div>
      {nota && <div className="nota">{nota}</div>}
    </div>
  );
}
