// Pruebas de lo que usa la web del dueño (migración 003): latidos, resumen del día igual al de la caja,
// más vendidos y stock bajo, siempre respetando quién ve qué.
// Correr:  cd nube/pruebas && npm test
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
const REFRESCO = 'eeeeeeee-0000-4000-8000-000000000001';
const QUESO = 'eeeeeeee-0000-4000-8000-000000000002';
const DIA = '2026-11-29';

let db;
let n = 0;
const uuid = () => `00000000-0000-4000-8000-${String(++n).padStart(12, '0')}`;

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
const resumen = async (tienda, dia = DIA) =>
  (await filas('SELECT resumen_dia($1, $2) AS r', [tienda, dia]))[0].r;

/** Venta con sus renglones [producto, cantidad (milésimas), precio, costo] y sus pagos [método, monto]. */
async function venta(tienda, turno, folio, fecha, renglones, pagos, { estado = 'COMPLETADA', descuento = 0 } = {}) {
  const id = uuid();
  const subtotal = renglones.reduce((s, [, c, p]) => s + Math.round((c * p) / 1000), 0);
  await q(`INSERT INTO ventas (id, tienda_id, folio, turno_id, cajero, subtotal, descuento, total, estado, fecha,
             actualizado_en) VALUES ($1, $2, $3, $4, 'Beto', $5, $6, $7, $8, $9, now())`,
    [id, tienda, folio, turno, subtotal, descuento, subtotal - descuento, estado, fecha]);
  for (const [prod, cant, precio, costo] of renglones) {
    await q(`INSERT INTO venta_detalle (id, tienda_id, venta_id, producto_id, cantidad, precio_unitario,
               costo_unitario, importe, actualizado_en) VALUES ($1, $2, $3, $4, $5, $6, $7, $8, now())`,
      [uuid(), tienda, id, prod, cant, precio, costo, Math.round((cant * precio) / 1000)]);
  }
  for (const [metodo, monto] of pagos) {
    await q(`INSERT INTO venta_pagos (id, tienda_id, venta_id, metodo, monto, actualizado_en)
             VALUES ($1, $2, $3, $4, $5, now())`, [uuid(), tienda, id, metodo, monto]);
  }
  return id;
}

before(async () => {
  db = new PGlite();
  await db.exec(readFileSync(join(aqui, 'auth_stub.sql'), 'utf8'));
  for (const f of readdirSync(migraciones).filter((f) => f.endsWith('.sql')).sort()) {
    await db.exec(readFileSync(join(migraciones, f), 'utf8'));
  }
  await db.exec(`
    INSERT INTO tiendas (id, nombre) VALUES ('${T1}', 'Centro'), ('${T2}', 'Norte');
    INSERT INTO auth.users (id, email) VALUES ('${DUENO}', 'd@x'), ('${CAJA1}', 'c1@x'), ('${CAJA2}', 'c2@x');
    INSERT INTO perfiles VALUES ('${DUENO}', 'DUENO', NULL), ('${CAJA1}', 'TIENDA', '${T1}'),
      ('${CAJA2}', 'TIENDA', '${T2}');
    INSERT INTO productos (id, codigo, nombre, tipo_venta, unidad, actualizado_en) VALUES
      ('${REFRESCO}', '7501055361540', 'Refresco', 'PIEZA', 'pza', now()),
      ('${QUESO}', 'Q1', 'Queso', 'PESO', 'kg', now());
  `);

  // Un día de la tienda Centro (Mazatlán, UTC-7), subido por su caja.
  await como(CAJA1, async () => {
    const turno = uuid();
    await q(`INSERT INTO turnos (id, tienda_id, cajero, abierto_en, fondo_inicial, estado, actualizado_en)
             VALUES ($1, $2, 'Beto', '2026-11-29T08:00:00-07:00', 50000, 'ABIERTO', now())`, [turno, T1]);
    // 2 refrescos a $18 (costo $12) + 0.750 kg de queso a $120 (costo $95.33): $36 + $90 = $126, descuento $1.
    await venta(T1, turno, 1, '2026-11-29T09:15:00-07:00',
      [[REFRESCO, 2000, 1800, 1200], [QUESO, 750, 12000, 9533]], [['EFECTIVO', 12500]], { descuento: 100 });
    await venta(T1, turno, 2, '2026-11-29T13:40:00-07:00', [[REFRESCO, 1000, 1800, 1200]], [['TARJETA', 1800]]);
    await venta(T1, turno, 3, '2026-11-29T23:30:00-07:00', [[REFRESCO, 1000, 1800, 1200]],
      [['EFECTIVO', 1000], ['FIADO', 800]]);
    await venta(T1, turno, 4, '2026-11-29T14:00:00-07:00', [[REFRESCO, 5000, 1800, 1200]], [['EFECTIVO', 9000]],
      { estado: 'CANCELADA' });
    // Ya es otro día en Mazatlán (aunque en UTC el 29 a las 23:30 también es 30): no cuenta.
    await venta(T1, turno, 5, '2026-11-30T00:10:00-07:00', [[REFRESCO, 1000, 1800, 1200]], [['EFECTIVO', 1800]]);

    const cliente = uuid();
    await q(`INSERT INTO clientes (id, tienda_id, nombre, saldo, actualizado_en) VALUES ($1, $2, 'Doña Mary', 300, now())`,
      [cliente, T1]);
    await q(`INSERT INTO abonos (id, tienda_id, cliente_id, turno_id, cajero, monto, metodo, saldo_anterior, saldo_nuevo,
               fecha, actualizado_en) VALUES ($1, $2, $3, $4, 'Beto', 500, 'EFECTIVO', 800, 300,
               '2026-11-29T18:00:00-07:00', now())`, [uuid(), T1, cliente, turno]);
    await q(`INSERT INTO movimientos_caja (id, tienda_id, turno_id, cajero, tipo, monto, concepto, fecha, actualizado_en)
             VALUES ($1, $2, $3, 'Beto', 'RETIRO', 2000, 'Garrafón', '2026-11-29T12:00:00-07:00', now()),
                    ($4, $2, $3, 'Beto', 'ENTRADA', 1000, 'Cambio', '2026-11-29T12:30:00-07:00', now())`,
      [uuid(), T1, turno, uuid()]);
    // Devolución de 1 refresco de la venta 2: deja de ser ganancia ($18 − $12 = $6).
    const venta2 = (await filas(`SELECT id FROM ventas WHERE tienda_id = $1 AND folio = 2`, [T1]))[0].id;
    const dev = uuid();
    await q(`INSERT INTO devoluciones (id, tienda_id, venta_id, turno_id, cajero, motivo, total, fecha, actualizado_en)
             VALUES ($1, $2, $3, $4, 'Beto', 'Caducado', 1800, '2026-11-29T15:00:00-07:00', now())`,
      [dev, T1, venta2, turno]);
    await q(`INSERT INTO devolucion_detalle (id, tienda_id, devolucion_id, producto_id, cantidad, importe, costo_unitario,
               actualizado_en) VALUES ($1, $2, $3, $4, 1000, 1800, 1200, now())`, [uuid(), T1, dev, REFRESCO]);

    await q(`INSERT INTO producto_tienda (producto_id, tienda_id, precio_venta, costo, stock_minimo, actualizado_en)
             VALUES ($1, $3, 1800, 1200, 5000, now()), ($2, $3, 12000, 9533, 1000, now())`, [REFRESCO, QUESO, T1]);
    await q(`INSERT INTO existencias (producto_id, tienda_id, stock, actualizado_en)
             VALUES ($1, $3, 4000, now()), ($2, $3, 2500, now())`, [REFRESCO, QUESO, T1]);
    await q(`INSERT INTO latidos (tienda_id, pendientes, zona_horaria, version_caja) VALUES ($1, 0, 'America/Mazatlan', '0.4.0')`,
      [T1]);
  });
});

test('el resumen del día da las mismas cifras que la caja', async () => {
  const r = await como(DUENO, () => resumen(T1));
  assert.equal(r.fondo, 50000);
  assert.equal(r.num_ventas, 3, 'las ventas 1, 2 y 3 (la 5 ya es del día 30 en Mazatlán)');
  assert.equal(r.total, 12500 + 1800 + 1800);
  assert.equal(r.descuentos, 100);
  assert.equal(r.num_canceladas, 1);
  assert.equal(r.monto_canceladas, 9000);
  assert.equal(r.ventas_efectivo, 13500);
  assert.equal(r.ventas_tarjeta, 1800);
  assert.equal(r.ventas_fiado, 800);
  assert.equal(r.abonos_efectivo, 500);
  assert.equal(r.retiros, 2000);
  assert.equal(r.entradas, 1000);
  assert.equal(r.efectivo_esperado, 50000 + 13500 + 500 + 1000 - 2000);
  // Ganancia: refrescos 4 × $6 = $24; queso $90 − round(95.33 × 0.75 = $71.4975 → $71.50) = $18.50;
  // − devolución $6 − descuento $1 = $35.50
  assert.equal(r.ganancia, 2400 + (9000 - 7150) - 600 - 100);
  assert.equal(r.por_hora.length, 24);
  assert.equal(r.por_hora[9], 12500);
  assert.equal(r.por_hora[13], 1800);
  assert.equal(r.por_hora[23], 1800);
  assert.equal(r.por_hora[14], 0, 'la cancelada no cuenta');
});

test('el día siguiente solo trae la venta de las 00:10', async () => {
  const r = await como(DUENO, () => resumen(T1, '2026-11-30'));
  assert.equal(r.num_ventas, 1);
  assert.equal(r.total, 1800);
  assert.equal(r.fondo, 0);
});

test('la otra tienda ve ceros en el resumen de Centro; sin cuenta no se puede llamar', async () => {
  const r = await como(CAJA2, () => resumen(T1));
  assert.equal(r.num_ventas, 0);
  assert.equal(r.total, 0);
  await assert.rejects(() => como(null, () => resumen(T1)), /permission denied/);
});

test('más vendidos: por importe, con las ventas canceladas fuera', async () => {
  const lista = await como(DUENO, () =>
    filas(`SELECT nombre, cantidad, importe FROM mas_vendidos($1, $2, $3)`, [[T1, T2], DIA, DIA]));
  assert.deepEqual(lista.map((x) => [x.nombre, Number(x.cantidad), Number(x.importe)]),
    [['Queso', 750, 9000], ['Refresco', 4000, 7200]]);
  const semana = await como(DUENO, () =>
    filas(`SELECT nombre, cantidad FROM mas_vendidos($1, $2, $3)`, [[T1], '2026-11-23', '2026-11-30']));
  assert.equal(Number(semana.find((x) => x.nombre === 'Refresco').cantidad), 5000);
});

test('stock bajo: solo activos con stock en o debajo del mínimo', async () => {
  const lista = await como(DUENO, () => filas(`SELECT nombre, stock, stock_minimo FROM stock_bajo($1)`, [[T1, T2]]));
  assert.deepEqual(lista.map((x) => x.nombre), ['Refresco']);
  assert.equal((await como(CAJA2, () => filas(`SELECT * FROM stock_bajo($1)`, [[T1]]))).length, 0);
});

test('latidos: la hora la pone el servidor; cada caja solo el suyo; zona inválida se rechaza', async () => {
  const [l] = await como(DUENO, () => filas(`SELECT visto_en, zona_horaria FROM latidos WHERE tienda_id = $1`, [T1]));
  assert.ok(Math.abs(new Date(l.visto_en) - Date.now()) < 60000);
  await como(CAJA2, async () => {
    await assert.rejects(() => q(`INSERT INTO latidos (tienda_id) VALUES ($1)`, [T1]), /row-level security/);
    await assert.rejects(() => q(`INSERT INTO latidos (tienda_id, zona_horaria) VALUES ($1, 'Marte/Olympus')`, [T2]),
      /time zone/);
    await q(`INSERT INTO latidos (tienda_id, visto_en) VALUES ($1, '2000-01-01')
             ON CONFLICT (tienda_id) DO UPDATE SET pendientes = 3`, [T2]);
  });
  const [l2] = await como(DUENO, () => filas(`SELECT visto_en FROM latidos WHERE tienda_id = $1`, [T2]));
  assert.ok(new Date(l2.visto_en).getFullYear() > 2000, 'no se deja poner una hora inventada');
  assert.equal((await como(CAJA2, () => filas(`SELECT * FROM latidos`))).length, 1, 'la caja 2 solo ve el suyo');
});
