// Pruebas del esquema de la nube: cada tienda solo ve y escribe lo suyo, el dueño ve todo,
// gana el último cambio, nadie borra y los traspasos respetan quién envía y quién recibe.
// Correr:  cd nube/pruebas && npm install && npm test
import { test, before } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { PGlite } from '@electric-sql/pglite';

const aqui = dirname(fileURLToPath(import.meta.url));
const migraciones = join(aqui, '..', 'migraciones');

const T1 = '11111111-1111-4111-8111-111111111111';
const T2 = '22222222-2222-4222-8222-222222222222';
const DUENO = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const CAJA1 = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';
const CAJA2 = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc';
const SIN_PERFIL = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd';
const PROD = 'eeeeeeee-0000-4000-8000-000000000001';

let db;
let n = 0;
const uuid = () => `00000000-0000-4000-8000-${String(++n).padStart(12, '0')}`;

/** Ejecuta fn como el usuario dado (null = anónimo), igual que PostgREST: rol + JWT. */
async function como(usuario, fn) {
  await db.exec(usuario ? 'SET ROLE authenticated' : 'SET ROLE anon');
  await db.query(`SELECT set_config('request.jwt.claims', $1, false)`,
    [usuario ? JSON.stringify({ sub: usuario, role: 'authenticated' }) : '']);
  try {
    return await fn();
  } finally {
    await db.exec('RESET ROLE');
    await db.query(`SELECT set_config('request.jwt.claims', '', false)`);
  }
}

const q = (sql, params) => db.query(sql, params);
const filas = async (sql, params) => (await q(sql, params)).rows;
const contar = async (sql, params) => Number((await q(sql, params)).rows[0].n);

async function turno(tienda, id = uuid()) {
  await q(`INSERT INTO turnos (id, tienda_id, cajero, abierto_en, fondo_inicial, estado, actualizado_en)
           VALUES ($1, $2, 'Beto', now(), 50000, 'ABIERTO', now())`, [id, tienda]);
  return id;
}

async function venta(tienda, turnoId, folio, id = uuid(), actualizado = new Date().toISOString()) {
  await q(`INSERT INTO ventas (id, tienda_id, folio, turno_id, cajero, subtotal, total, estado, fecha, actualizado_en)
           VALUES ($1, $2, $3, $4, 'Beto', 2000, 2000, 'COMPLETADA', now(), $5)
           ON CONFLICT (id) DO UPDATE SET total = excluded.total, estado = excluded.estado,
             actualizado_en = excluded.actualizado_en`, [id, tienda, folio, turnoId, actualizado]);
  return id;
}

async function traspaso(origen, destino, folio, id = uuid()) {
  await q(`INSERT INTO traspasos (id, folio, tienda_origen_id, tienda_destino_id, estado, enviado_en, enviado_por,
             actualizado_en) VALUES ($1, $2, $3, $4, 'ENVIADO', now(), 'Ana', now())`, [id, folio, origen, destino]);
  return id;
}

before(async () => {
  db = new PGlite();
  await db.exec(readFileSync(join(aqui, 'auth_stub.sql'), 'utf8'));
  for (const f of readdirSync(migraciones).filter((f) => f.endsWith('.sql')).sort()) {
    await db.exec(readFileSync(join(migraciones, f), 'utf8'));
  }
  // Alta de tiendas y cuentas, como se hace a mano en Supabase (nube/CUENTAS.md).
  await db.exec(`
    INSERT INTO tiendas (id, nombre) VALUES ('${T1}', 'Centro'), ('${T2}', 'Norte');
    INSERT INTO auth.users (id, email) VALUES ('${DUENO}', 'd@x'), ('${CAJA1}', 'c1@x'), ('${CAJA2}', 'c2@x'),
      ('${SIN_PERFIL}', 'z@x');
    INSERT INTO perfiles VALUES ('${DUENO}', 'DUENO', NULL), ('${CAJA1}', 'TIENDA', '${T1}'),
      ('${CAJA2}', 'TIENDA', '${T2}');
    INSERT INTO productos (id, codigo, nombre, tipo_venta, unidad, actualizado_en)
      VALUES ('${PROD}', '7501055361540', 'Refresco', 'PIEZA', 'pza', now());
  `);
});

test('el esquema se aplica completo', async () => {
  assert.equal((await filas('SELECT max(version) AS v FROM esquema_version'))[0].v, 3);
});

test('permisos de tabla: anon nada; authenticated solo SELECT, INSERT y UPDATE (nada de TRUNCATE ni DELETE)', async () => {
  const sobrantes = await filas(`SELECT grantee, table_name, privilege_type FROM information_schema.role_table_grants
    WHERE table_schema = 'public' AND (grantee = 'anon'
      OR (grantee = 'authenticated' AND privilege_type NOT IN ('SELECT', 'INSERT', 'UPDATE')))`);
  assert.deepEqual(sobrantes, []);
  assert.deepEqual(await filas(`SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND NOT rowsecurity`), [],
    'todas las tablas con RLS');
});

test('cada caja sube sus ventas y no puede escribir a nombre de la otra tienda', async () => {
  await como(CAJA1, async () => {
    const t = await turno(T1);
    await venta(T1, t, 1);
  });
  await como(CAJA1, async () => {
    await assert.rejects(() => turno(T2), /row-level security/);
  });
});

test('una tienda no ve los datos de la otra; el dueño ve las dos', async () => {
  await como(CAJA2, async () => {
    const t = await turno(T2);
    await venta(T2, t, 1);
  });
  assert.equal(await como(CAJA1, () => contar('SELECT count(*) AS n FROM ventas WHERE tienda_id = $1', [T2])), 0);
  assert.equal(await como(CAJA2, () => contar('SELECT count(*) AS n FROM ventas WHERE tienda_id = $1', [T1])), 0);
  assert.equal(await como(CAJA2, () => contar('SELECT count(*) AS n FROM turnos')), 1);
  assert.equal(await como(DUENO, () => contar('SELECT count(DISTINCT tienda_id) AS n FROM ventas')), 2);
});

test('una caja no puede mover un renglón propio a la otra tienda', async () => {
  await como(CAJA1, async () => {
    await assert.rejects(() => q(`UPDATE turnos SET tienda_id = $1, actualizado_en = now()`, [T2]),
      /row-level security/);
  });
});

test('anónimos y usuarios sin perfil no ven nada', async () => {
  await como(null, async () => {
    await assert.rejects(() => q('SELECT * FROM ventas'), /permission denied/);
    await assert.rejects(() => q('SELECT * FROM productos'), /permission denied/);
  });
  await como(SIN_PERFIL, async () => {
    assert.equal(await contar('SELECT count(*) AS n FROM ventas'), 0);
    assert.equal(await contar('SELECT count(*) AS n FROM productos'), 0);
    assert.equal(await contar('SELECT count(*) AS n FROM tiendas'), 0);
  });
});

test('nadie borra, ni el dueño', async () => {
  for (const u of [DUENO, CAJA1]) {
    await como(u, async () => {
      await assert.rejects(() => q('DELETE FROM ventas'), /permission denied/);
      await assert.rejects(() => q('DELETE FROM productos'), /permission denied/);
    });
  }
});

test('nadie se da permisos: perfiles y alta de tiendas cerrados', async () => {
  await como(CAJA1, async () => {
    await assert.rejects(() => q(`UPDATE perfiles SET rol = 'DUENO', tienda_id = NULL`), /permission denied/);
    await assert.rejects(() => q(`INSERT INTO perfiles VALUES ($1, 'DUENO', NULL)`, [SIN_PERFIL]),
      /permission denied/);
    await assert.rejects(() => q(`INSERT INTO tiendas (nombre) VALUES ('Pirata')`), /permission denied/);
    assert.equal((await q(`UPDATE tiendas SET nombre = 'X', actualizado_en = now()`)).affectedRows, 0);
    assert.equal(await contar('SELECT count(*) AS n FROM perfiles'), 1, 'solo ve su propio perfil');
  });
  await como(DUENO, async () => {
    assert.equal((await q(`UPDATE tiendas SET nombre = 'Centro Histórico', actualizado_en = now() WHERE id = $1`,
      [T1])).affectedRows, 1);
  });
});

test('subir la misma venta dos veces no la duplica', async () => {
  await como(CAJA1, async () => {
    const t = await turno(T1);
    const id = uuid();
    await venta(T1, t, 50, id);
    await venta(T1, t, 50, id);
    assert.equal(await contar('SELECT count(*) AS n FROM ventas WHERE id = $1', [id]), 1);
  });
});

test('gana el último cambio y el número de cambio siempre crece', async () => {
  await como(CAJA1, async () => {
    const t = await turno(T1);
    const id = await venta(T1, t, 60, uuid(), '2026-11-29T10:00:00Z');
    const c1 = Number((await filas('SELECT cambio FROM ventas WHERE id = $1', [id]))[0].cambio);

    // cancelación hecha a las 11:00
    await q(`UPDATE ventas SET estado = 'CANCELADA', actualizado_en = '2026-11-29T11:00:00Z' WHERE id = $1`, [id]);
    // llega tarde una copia de las 10:30: se ignora
    await q(`UPDATE ventas SET estado = 'COMPLETADA', actualizado_en = '2026-11-29T10:30:00Z' WHERE id = $1`, [id]);
    const r = (await filas('SELECT estado, cambio FROM ventas WHERE id = $1', [id]))[0];
    assert.equal(r.estado, 'CANCELADA');
    assert.ok(Number(r.cambio) > c1);
  });
});

test('precios por tienda: el dueño edita los de cualquier tienda, cada caja solo los suyos', async () => {
  await como(DUENO, async () => {
    for (const [t, precio] of [[T1, 2000], [T2, 2200]]) {
      await q(`INSERT INTO producto_tienda (producto_id, tienda_id, precio_venta, actualizado_en)
               VALUES ($1, $2, $3, now())`, [PROD, t, precio]);
    }
  });
  await como(CAJA1, async () => {
    assert.equal((await q(`UPDATE producto_tienda SET precio_venta = 1, actualizado_en = now() WHERE tienda_id = $1`,
      [T2])).affectedRows, 0, 'no toca el precio de la otra tienda');
    assert.equal((await q(`UPDATE producto_tienda SET precio_venta = 2100, actualizado_en = now()
                           WHERE tienda_id = $1`, [T1])).affectedRows, 1);
    assert.deepEqual((await filas('SELECT precio_venta FROM producto_tienda')).map((r) => Number(r.precio_venta)),
      [2100], 'solo ve su precio');
  });
  await como(DUENO, async () => {
    assert.equal(await contar('SELECT count(*) AS n FROM producto_tienda'), 2);
  });
});

test('el stock solo lo escribe la caja de esa tienda', async () => {
  await como(CAJA1, async () => {
    await q(`INSERT INTO existencias (producto_id, tienda_id, stock, actualizado_en) VALUES ($1, $2, 47000, now())`,
      [PROD, T1]);
  });
  await como(DUENO, async () => {
    await assert.rejects(() => q(`INSERT INTO existencias (producto_id, tienda_id, stock, actualizado_en)
                                  VALUES ($1, $2, 1, now())`, [PROD, T2]), /row-level security/);
    assert.equal((await q(`UPDATE existencias SET stock = 0, actualizado_en = now()`)).affectedRows, 0);
    assert.equal(await contar('SELECT count(*) AS n FROM existencias'), 1, 'pero sí lo ve');
  });
});

test('el catálogo común lo leen y escriben las dos cajas y el dueño', async () => {
  await como(CAJA2, async () => {
    await q(`INSERT INTO categorias (id, nombre, actualizado_en) VALUES ($1, 'Bebidas', now())`, [uuid()]);
    assert.equal(await contar('SELECT count(*) AS n FROM productos'), 1);
  });
  await como(CAJA1, async () => {
    assert.equal(await contar(`SELECT count(*) AS n FROM categorias WHERE nombre = 'Bebidas'`), 1);
    // código repetido: la caja debe adoptar el uuid existente (Fase 12), no crear otro
    await assert.rejects(() => q(`INSERT INTO productos (id, codigo, nombre, tipo_venta, unidad, actualizado_en)
                                  VALUES ($1, '7501055361540', 'Otro', 'PIEZA', 'pza', now())`, [uuid()]),
      /duplicate key/);
  });
});

test('traspaso: envía la tienda 1, recibe la tienda 2 con diferencia', async () => {
  const id = await como(CAJA1, () => traspaso(T1, T2, 1));
  const det = uuid();
  await como(CAJA1, () => q(`INSERT INTO traspaso_detalle (id, traspaso_id, producto_id, cantidad_enviada,
      costo_unitario, actualizado_en) VALUES ($1, $2, $3, 10000, 1200, now())`, [det, id, PROD]));

  await como(CAJA2, async () => {
    await assert.rejects(() => traspaso(T1, T2, 2), /row-level security|Solo la tienda que envía/,
      'no puede crear traspasos a nombre de la tienda 1');
    assert.equal(await contar('SELECT count(*) AS n FROM traspaso_detalle WHERE traspaso_id = $1', [id]), 1);
    await assert.rejects(() => q(`UPDATE traspasos SET estado = 'CANCELADO', actualizado_en = now() WHERE id = $1`,
      [id]), /Solo la tienda que envía puede cancelar/);
    await assert.rejects(() => q(`UPDATE traspaso_detalle SET cantidad_enviada = 1, actualizado_en = now()
                                  WHERE id = $1`, [det]), /No se puede cambiar lo enviado/);
  });
  await como(CAJA1, async () => {
    await assert.rejects(() => q(`UPDATE traspasos SET estado = 'RECIBIDO', actualizado_en = now() WHERE id = $1`,
      [id]), /Solo la tienda que recibe/);
    await assert.rejects(() => q(`UPDATE traspaso_detalle SET cantidad_recibida = 10000, actualizado_en = now()
                                  WHERE id = $1`, [det]), /Solo la tienda que recibe/);
  });
  await como(CAJA2, async () => {
    await q(`UPDATE traspaso_detalle SET cantidad_recibida = 9000, nota_diferencia = 'Llegó una rota',
             actualizado_en = now() WHERE id = $1`, [det]);
    await q(`UPDATE traspasos SET estado = 'RECIBIDO_CON_DIFERENCIA', recibido_en = now(), recibido_por = 'Luis',
             actualizado_en = now() WHERE id = $1`, [id]);
  });
  await como(CAJA1, async () => {
    await assert.rejects(() => q(`UPDATE traspasos SET estado = 'CANCELADO', actualizado_en = now() WHERE id = $1`,
      [id]), /ya está RECIBIDO_CON_DIFERENCIA/);
    assert.equal((await filas('SELECT cantidad_recibida FROM traspaso_detalle WHERE id = $1', [det]))[0]
      .cantidad_recibida, 9000);
  });
  assert.equal(await como(DUENO, () => contar('SELECT count(*) AS n FROM traspasos')), 1);
});

test('traspaso: solo la tienda que envía lo cancela', async () => {
  const id = await como(CAJA1, () => traspaso(T1, T2, 3));
  await como(CAJA1, () => q(`UPDATE traspasos SET estado = 'CANCELADO', cancelado_en = now(), cancelado_por = 'Ana',
                             actualizado_en = now() WHERE id = $1`, [id]));
  await como(CAJA1, async () => {
    await assert.rejects(() => q(`UPDATE traspasos SET folio = 99, actualizado_en = now() WHERE id = $1`, [id]),
      /datos de envío/);
    await assert.rejects(() => q(`INSERT INTO traspaso_detalle (id, traspaso_id, producto_id, cantidad_enviada,
        costo_unitario, actualizado_en) VALUES ($1, $2, $3, 1000, 1, now())`, [uuid(), id, PROD]),
      /mientras el traspaso está ENVIADO/);
  });
});
