import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import type { Session } from '@supabase/supabase-js';
import { AMBIENTE, supabase } from './supabase';
import { ContextoTiendas, Estado } from './comunes';
import { mensajeDeError, rolActual, tiendas as leerTiendas, type Tienda } from './datos';
import { haceCuanto, minutosDesde } from './fechas';
import Hoy from './pantallas/Hoy';
import Ventas from './pantallas/Ventas';
import Cortes from './pantallas/Cortes';
import Productos from './pantallas/Productos';
import Categorias from './pantallas/Categorias';
import { Fiados, MasVendidos, StockBajo, Traspasos } from './pantallas/Consultas';

type Pantalla = 'hoy' | 'ventas' | 'cortes' | 'productos' | 'mas'
  | 'masvendidos' | 'stock' | 'fiados' | 'traspasos' | 'categorias';

const NAV: { clave: Pantalla; texto: string; ico: string }[] = [
  { clave: 'hoy', texto: 'Hoy', ico: '📊' },
  { clave: 'ventas', texto: 'Ventas', ico: '🧾' },
  { clave: 'cortes', texto: 'Cortes', ico: '💵' },
  { clave: 'productos', texto: 'Productos', ico: '📦' },
  { clave: 'mas', texto: 'Más', ico: '☰' },
];

const MAS: { clave: Pantalla; texto: string; ico: string; desc: string }[] = [
  { clave: 'masvendidos', texto: 'Más vendidos', ico: '🏆', desc: 'Día, semana o mes' },
  { clave: 'stock', texto: 'Stock bajo', ico: '⚠️', desc: 'Lo que hay que surtir' },
  { clave: 'fiados', texto: 'Fiados', ico: '📒', desc: 'Quién debe y cuánto' },
  { clave: 'traspasos', texto: 'Traspasos', ico: '🚚', desc: 'Entre tiendas' },
  { clave: 'categorias', texto: 'Categorías', ico: '🏷️', desc: 'Agregar y renombrar' },
];

const TITULO: Record<Pantalla, string> = {
  hoy: 'Hoy', ventas: 'Ventas', cortes: 'Cortes de caja', productos: 'Productos y precios', mas: 'Más',
  masvendidos: 'Más vendidos', stock: 'Stock bajo', fiados: 'Fiados', traspasos: 'Traspasos', categorias: 'Categorías',
};

const leer = (k: string) => { try { return localStorage.getItem(k); } catch { return null; } };
const escribir = (k: string, v: string) => { try { localStorage.setItem(k, v); } catch { /* sin almacenamiento */ } };

export default function App() {
  const [sesion, setSesion] = useState<Session | null | undefined>(undefined);

  useEffect(() => {
    supabase.auth.getSession().then(({ data }) => setSesion(data.session));
    const { data } = supabase.auth.onAuthStateChange((_e, s) => setSesion(s));
    return () => data.subscription.unsubscribe();
  }, []);

  if (sesion === undefined) return <p className="vacio">Cargando…</p>;
  if (!sesion) return <Login />;
  return <Principal correo={sesion.user.email ?? ''} />;
}

function Login() {
  const [correo, setCorreo] = useState('');
  const [contrasena, setContrasena] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [entrando, setEntrando] = useState(false);

  async function entrar(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setEntrando(true);
    const { error } = await supabase.auth.signInWithPassword({ email: correo.trim(), password: contrasena });
    setEntrando(false);
    if (error) {
      setError(/invalid/i.test(error.message) ? 'Correo o contraseña incorrectos.' : mensajeDeError(error));
    }
  }

  return (
    <form className="login" onSubmit={entrar}>
      <h1>Mis tiendas</h1>
      <p className="sec">Entra con la cuenta del dueño.</p>
      {AMBIENTE !== 'produccion' && <p><span className="etiqueta-ambiente">Pruebas</span></p>}
      {error && <div className="mensaje error" role="alert">{error}</div>}
      <label className="campo"><span>Correo</span>
        <input type="email" autoComplete="username" value={correo} onChange={(e) => setCorreo(e.target.value)} required /></label>
      <label className="campo"><span>Contraseña</span>
        <input type="password" autoComplete="current-password" value={contrasena}
          onChange={(e) => setContrasena(e.target.value)} required /></label>
      <button className="boton" type="submit" disabled={entrando}>{entrando ? 'Entrando…' : 'Entrar'}</button>
    </form>
  );
}

function Principal({ correo }: { correo: string }) {
  const [rol, setRol] = useState<string | null | undefined>(undefined);
  const [todas, setTodas] = useState<Tienda[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [eleccion, setEleccion] = useState<string>(() => leer('tienda-elegida') ?? 'todas');
  const [pantalla, setPantalla] = useState<Pantalla>('hoy');
  const [vuelta, setVuelta] = useState(0);
  const [, setReloj] = useState(0);

  const cargarTiendas = useCallback(async () => {
    try {
      setError(null);
      const r = await rolActual();
      setRol(r);
      if (r === 'DUENO') setTodas(await leerTiendas());
    } catch (e) {
      setError(mensajeDeError(e));
      setRol((x) => (x === undefined ? null : x));
    }
  }, []);

  useEffect(() => { cargarTiendas(); }, [cargarTiendas]);
  // "hace X min" se recalcula cada 30 s y los latidos se vuelven a pedir cada minuto.
  useEffect(() => {
    const a = window.setInterval(() => setReloj((x) => x + 1), 30000);
    const b = window.setInterval(cargarTiendas, 60000);
    return () => { window.clearInterval(a); window.clearInterval(b); };
  }, [cargarTiendas]);

  const elegidas = useMemo(() => {
    const una = todas.filter((t) => t.id === eleccion);
    return una.length ? una : todas;
  }, [todas, eleccion]);
  const contexto = useMemo(() => ({ todas, elegidas, vuelta }), [todas, elegidas, vuelta]);

  const elegir = (id: string) => { setEleccion(id); escribir('tienda-elegida', id); };
  const actualizar = () => { setVuelta((v) => v + 1); cargarTiendas(); };
  const salir = () => supabase.auth.signOut();

  if (rol === undefined) return <p className="vacio">Cargando…</p>;
  if (rol !== 'DUENO') {
    return (
      <div className="login">
        <h1>Mis tiendas</h1>
        {error ? <div className="mensaje error">{error}</div> : (
          <div className="mensaje aviso">La cuenta {correo} no es la del dueño. Esta página es solo para el dueño;
            las cuentas de las cajas se usan en la caja.</div>
        )}
        <button className="boton" onClick={error ? cargarTiendas : salir}>{error ? 'Reintentar' : 'Salir'}</button>
        {error && <button className="boton secundario" onClick={salir}>Salir</button>}
      </div>
    );
  }

  const enMas = MAS.some((m) => m.clave === pantalla);

  return (
    <ContextoTiendas.Provider value={contexto}>
      <div className="app">
        <header className="barra">
          <div className="barra-fila">
            <h1>{TITULO[pantalla]}</h1>
            {AMBIENTE !== 'produccion' && <span className="etiqueta-ambiente">Pruebas</span>}
            <button className="boton secundario chico" onClick={actualizar} aria-label="Actualizar">↻ Actualizar</button>
            <button className="boton secundario chico" onClick={salir}>Salir</button>
          </div>
          {todas.length > 1 && (
            <div className="chips" role="group" aria-label="Tienda">
              {todas.map((t) => (
                <button key={t.id} className={`chip${eleccion === t.id ? ' activo' : ''}`} onClick={() => elegir(t.id)}>
                  {t.nombre}</button>
              ))}
              <button className={`chip${elegidas.length === todas.length && todas.length > 1 ? ' activo' : ''}`}
                onClick={() => elegir('todas')}>Ambas</button>
            </div>
          )}
          <div className="latidos">
            {elegidas.map((t) => {
              const viejo = minutosDesde(t.vistoEn) > 15;
              return (
                <span key={t.id} title={t.versionCaja ? `Caja versión ${t.versionCaja}` : undefined}>
                  <span className={`punto${viejo ? ' viejo' : ''}`} />
                  {t.nombre}: {t.vistoEn ? `actualizado ${haceCuanto(t.vistoEn)}` : 'la caja aún no se reporta'}
                  {t.pendientes > 0 ? ` · ${t.pendientes} por subir` : ''}
                </span>
              );
            })}
          </div>
        </header>

        <main>
          {error && <div className="mensaje error" role="alert">{error}</div>}
          {todas.length === 0 ? <Estado cargando={false} error={null} vacio>No hay tiendas dadas de alta.</Estado> : (
            <>
              {pantalla === 'hoy' && <Hoy />}
              {pantalla === 'ventas' && <Ventas />}
              {pantalla === 'cortes' && <Cortes />}
              {pantalla === 'productos' && <Productos />}
              {pantalla === 'masvendidos' && <MasVendidos />}
              {pantalla === 'stock' && <StockBajo />}
              {pantalla === 'fiados' && <Fiados />}
              {pantalla === 'traspasos' && <Traspasos />}
              {pantalla === 'categorias' && <Categorias />}
              {pantalla === 'mas' && (
                <div className="menu-mas">
                  {MAS.map((m) => (
                    <button key={m.clave} onClick={() => setPantalla(m.clave)}>
                      <span className="ico">{m.ico}</span><strong>{m.texto}</strong><br />
                      <span className="sec chico">{m.desc}</span>
                    </button>
                  ))}
                </div>
              )}
              {enMas && (
                <button className="boton secundario" style={{ marginTop: 12 }} onClick={() => setPantalla('mas')}>
                  ◀ Volver a Más</button>
              )}
            </>
          )}
          <p className="sec chico" style={{ textAlign: 'center', marginTop: 24 }}>{correo}</p>
        </main>

        <nav className="nav" aria-label="Secciones">
          {NAV.map((n) => (
            <button key={n.clave} className={pantalla === n.clave || (n.clave === 'mas' && enMas) ? 'activo' : ''}
              onClick={() => setPantalla(n.clave)} aria-current={pantalla === n.clave ? 'page' : undefined}>
              <span className="ico" aria-hidden="true">{n.ico}</span>{n.texto}
            </button>
          ))}
        </nav>
      </div>
    </ContextoTiendas.Provider>
  );
}
