import { useState } from 'react';
import { Estado, useCarga } from '../comunes';
import { categorias, guardarCategoria, mensajeDeError } from '../datos';

/** Categorías del catálogo común: agregar y renombrar (las cajas las reciben al sincronizar). */
export default function Categorias() {
  const { datos, error, cargando, recargar } = useCarga(categorias, []);
  const [nueva, setNueva] = useState('');
  const [editando, setEditando] = useState<{ id: string; nombre: string } | null>(null);
  const [problema, setProblema] = useState<string | null>(null);

  async function guardar(c: { id?: string; nombre: string }) {
    setProblema(null);
    const n = c.nombre.trim();
    if (!n) { setProblema('Escribe el nombre.'); return; }
    if (datos?.some((x) => x.nombre.toLowerCase() === n.toLowerCase() && x.id !== c.id)) {
      setProblema(`Ya existe la categoría "${n}".`);
      return;
    }
    try {
      await guardarCategoria({ ...c, nombre: n });
      setNueva('');
      setEditando(null);
      recargar();
    } catch (e) {
      setProblema(mensajeDeError(e));
    }
  }

  return (
    <>
      <div className="herramientas">
        <input className="crece" type="text" placeholder="Nueva categoría" value={nueva}
          onChange={(e) => setNueva(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') guardar({ nombre: nueva }); }}
          aria-label="Nombre de la nueva categoría" />
        <button className="boton" onClick={() => guardar({ nombre: nueva })}>+ Agregar</button>
      </div>
      {problema && <div className="mensaje error" role="alert">{problema}</div>}
      <Estado cargando={cargando && !datos} error={error} vacio={!!datos && datos.length === 0}>
        Todavía no hay categorías.
      </Estado>
      {datos && datos.length > 0 && (
        <ul className="lista">
          {datos.map((c) => (
            <li key={c.id} style={{ padding: '6px 12px', display: 'flex', gap: 8, alignItems: 'center' }}>
              {editando?.id === c.id ? (
                <>
                  <input type="text" value={editando.nombre} autoFocus
                    onChange={(e) => setEditando({ id: c.id, nombre: e.target.value })}
                    onKeyDown={(e) => { if (e.key === 'Enter') guardar(editando); if (e.key === 'Escape') setEditando(null); }} />
                  <button className="boton chico" onClick={() => guardar(editando)}>Guardar</button>
                  <button className="boton secundario chico" onClick={() => setEditando(null)}>Cancelar</button>
                </>
              ) : (
                <>
                  <span style={{ flex: 1 }}>{c.nombre}</span>
                  <button className="boton secundario chico" onClick={() => setEditando({ ...c })}>Renombrar</button>
                </>
              )}
            </li>
          ))}
        </ul>
      )}
      <p className="sec chico">Para quitar una categoría, hazlo en la caja (solo se quita si está vacía).</p>
    </>
  );
}
