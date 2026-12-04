// Fechas con la zona horaria de cada tienda (la reporta su caja en la tabla latidos).

export const ZONA_DEFAULT = 'America/Mazatlan';

function partes(fecha: Date, zona: string) {
  const f = new Intl.DateTimeFormat('en-US', {
    timeZone: zona, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
  });
  const p: Record<string, string> = {};
  for (const x of f.formatToParts(fecha)) p[x.type] = x.value;
  return p;
}

/** "YYYY-MM-DD" de hoy en esa zona. */
export function hoyEn(zona: string, ahora = new Date()): string {
  const p = partes(ahora, zona);
  return `${p.year}-${p.month}-${p.day}`;
}

/** Suma días a "YYYY-MM-DD". */
export function sumarDias(dia: string, n: number): string {
  const [y, m, d] = dia.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + n)).toISOString().slice(0, 10);
}

/** Minutos que la zona está adelantada respecto a UTC en ese instante (Mazatlán: -420). */
function desfase(zona: string, instante: number): number {
  const p = partes(new Date(instante), zona);
  const comoUtc = Date.UTC(+p.year, +p.month - 1, +p.day, +p.hour, +p.minute, +p.second);
  return Math.round((comoUtc - Math.floor(instante / 1000) * 1000) / 60000);
}

/** Instante (ISO UTC) en que empieza ese día en esa zona. */
export function inicioDelDia(dia: string, zona: string): string {
  const [y, m, d] = dia.split('-').map(Number);
  const local = Date.UTC(y, m - 1, d);
  let t = local - desfase(zona, local) * 60000;
  t = local - desfase(zona, t) * 60000; // segunda vuelta por si ese día cambia el horario
  return new Date(t).toISOString();
}

/** [desde, hasta) de un rango de días completos en esa zona. */
export function rango(desde: string, hasta: string, zona: string): [string, string] {
  return [inicioDelDia(desde, zona), inicioDelDia(sumarDias(hasta, 1), zona)];
}

/** "9:15 p.m." en la zona de la tienda. */
export function hora(iso: string, zona: string): string {
  return new Intl.DateTimeFormat('es-MX', { timeZone: zona, hour: 'numeric', minute: '2-digit' }).format(new Date(iso));
}

/** "29 nov 2026, 9:15 p.m." en la zona de la tienda. */
export function fechaHora(iso: string, zona: string): string {
  return new Intl.DateTimeFormat('es-MX', {
    timeZone: zona, day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit',
  }).format(new Date(iso));
}

/** "domingo, 29 de noviembre". */
export function diaLargo(dia: string): string {
  const [y, m, d] = dia.split('-').map(Number);
  return new Intl.DateTimeFormat('es-MX', { timeZone: 'UTC', weekday: 'long', day: 'numeric', month: 'long' })
    .format(new Date(Date.UTC(y, m - 1, d)));
}

/** "hace 3 min", "hace 2 h", "hace 3 días". */
export function haceCuanto(iso: string | null | undefined, ahora = Date.now()): string {
  if (!iso) return 'nunca';
  const min = Math.max(0, Math.floor((ahora - new Date(iso).getTime()) / 60000));
  if (min < 1) return 'hace un momento';
  if (min < 60) return `hace ${min} min`;
  const h = Math.floor(min / 60);
  if (h < 24) return `hace ${h} h`;
  const d = Math.floor(h / 24);
  return `hace ${d} ${d === 1 ? 'día' : 'días'}`;
}

/** Minutos desde ese instante (para pintar en ámbar un latido viejo). */
export function minutosDesde(iso: string | null | undefined, ahora = Date.now()): number {
  return iso ? (ahora - new Date(iso).getTime()) / 60000 : Infinity;
}
