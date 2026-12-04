import { describe, expect, test } from 'vitest';
import { cantidad, cantidadParaCampo, dinero, dineroParaCampo, leerCantidad, leerDinero } from './formato';
import { haceCuanto, hoyEn, inicioDelDia, rango, sumarDias } from './fechas';

describe('dinero (centavos), igual que la caja', () => {
  test('formatea', () => {
    expect(dinero(123450)).toBe('$1,234.50');
    expect(dinero(5)).toBe('$0.05');
    expect(dinero(-500)).toBe('-$5.00');
    expect(dinero('166000')).toBe('$1,660.00');
    expect(dinero(null)).toBe('$0.00');
  });
  test('lee sin errores de punto flotante', () => {
    expect(leerDinero('12.10')).toBe(1210);
    expect(leerDinero('$1,234.5')).toBe(123450);
    expect(leerDinero('0.07')).toBe(7);
    expect(leerDinero('18')).toBe(1800);
    expect(leerDinero('1.234')).toBeNull();
    expect(leerDinero('-3')).toBeNull();
    expect(leerDinero('abc')).toBeNull();
    expect(leerDinero('')).toBeNull();
  });
  test('ida y vuelta por el campo', () => {
    for (const c of [0, 7, 1210, 123450]) expect(leerDinero(dineroParaCampo(c))).toBe(c);
  });
});

describe('cantidades (milésimas)', () => {
  test('formatea con unidad', () => {
    expect(cantidad(3000, 'PIEZA', 'pza')).toBe('3 pza');
    expect(cantidad(750, 'PESO', 'kg')).toBe('0.750 kg');
    expect(cantidad(1500, 'PIEZA', '')).toBe('1.500 pza');
    expect(cantidad(1234000, 'PIEZA', null)).toBe('1,234 pza');
  });
  test('lee: pieza solo enteros, peso hasta 3 decimales', () => {
    expect(leerCantidad('5', 'PIEZA')).toBe(5000);
    expect(leerCantidad('2.5', 'PIEZA')).toBeNull();
    expect(leerCantidad('0.25', 'PESO')).toBe(250);
    expect(leerCantidad('1.2345', 'PESO')).toBeNull();
  });
  test('ida y vuelta por el campo', () => {
    expect(cantidadParaCampo(5000)).toBe('5');
    expect(cantidadParaCampo(2500)).toBe('2.5');
    expect(cantidadParaCampo(1050)).toBe('1.05');
    expect(leerCantidad(cantidadParaCampo(1250), 'PESO')).toBe(1250);
  });
});

describe('fechas con la zona de la tienda', () => {
  const MZT = 'America/Mazatlan';
  test('hoy en Mazatlán aunque en UTC ya sea mañana', () => {
    expect(hoyEn(MZT, new Date('2026-11-30T06:30:00Z'))).toBe('2026-11-29');
    expect(hoyEn(MZT, new Date('2026-11-30T07:00:00Z'))).toBe('2026-11-30');
  });
  test('el día empieza a las 00:00 locales', () => {
    expect(inicioDelDia('2026-11-29', MZT)).toBe('2026-11-29T07:00:00.000Z');
    expect(inicioDelDia('2026-11-29', 'America/Mexico_City')).toBe('2026-11-29T06:00:00.000Z');
    expect(rango('2026-11-29', '2026-11-29', MZT)).toEqual(['2026-11-29T07:00:00.000Z', '2026-11-30T07:00:00.000Z']);
  });
  test('zona con cambio de horario', () => {
    expect(inicioDelDia('2026-07-01', 'America/Tijuana')).toBe('2026-07-01T07:00:00.000Z');
    expect(inicioDelDia('2026-12-01', 'America/Tijuana')).toBe('2026-12-01T08:00:00.000Z');
  });
  test('sumar días cruza meses', () => {
    expect(sumarDias('2026-11-30', 1)).toBe('2026-12-01');
    expect(sumarDias('2026-03-01', -1)).toBe('2026-02-28');
  });
  test('hace cuánto', () => {
    const ahora = Date.parse('2026-11-29T20:00:00Z');
    expect(haceCuanto('2026-11-29T19:57:00Z', ahora)).toBe('hace 3 min');
    expect(haceCuanto('2026-11-29T17:00:00Z', ahora)).toBe('hace 3 h');
    expect(haceCuanto(null, ahora)).toBe('nunca');
  });
});
