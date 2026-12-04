// Formatos iguales a los de la caja: dinero en centavos y cantidades en milésimas (util/Dinero y util/Cantidad).

export type TipoVenta = 'PIEZA' | 'PESO' | 'FRACCION';

export const UNIDAD_DEFAULT: Record<TipoVenta, string> = { PIEZA: 'pza', PESO: 'kg', FRACCION: 'm' };
export const ETIQUETA_TIPO: Record<TipoVenta, string> = { PIEZA: 'Pieza', PESO: 'Peso', FRACCION: 'Fracción' };

const miles = (entero: bigint) => entero.toString().replace(/\B(?=(\d{3})+(?!\d))/g, ',');

/** 123450 → "$1,234.50"; -500 → "-$5.00". */
export function dinero(centavos: number | string | null | undefined): string {
  const c = BigInt(Math.round(Number(centavos ?? 0)));
  const neg = c < 0n;
  const abs = neg ? -c : c;
  return `${neg ? '-' : ''}$${miles(abs / 100n)}.${(abs % 100n).toString().padStart(2, '0')}`;
}

/** 750 PESO → "0.750 kg"; 3000 PIEZA → "3 pza". */
export function cantidad(milesimas: number | string, tipo: TipoVenta, unidad?: string | null): string {
  const m = BigInt(Math.round(Number(milesimas)));
  const neg = m < 0n;
  const abs = neg ? -m : m;
  const entero = abs / 1000n;
  const frac = abs % 1000n;
  const texto = tipo === 'PIEZA' && frac === 0n ? miles(entero) : `${miles(entero)}.${frac.toString().padStart(3, '0')}`;
  return `${neg ? '-' : ''}${texto} ${unidad && unidad.trim() ? unidad : UNIDAD_DEFAULT[tipo]}`;
}

/**
 * "12.5", "$1,234.50" → centavos, sin pasar por punto flotante (12.10 nunca se vuelve 12.0999).
 * Regresa null si no es un monto válido (vacío, negativo, más de 2 decimales, letras).
 */
export function leerDinero(texto: string): number | null {
  const t = texto.replace(/[$,\s]/g, '');
  const m = /^(\d{1,9})(?:\.(\d{0,2}))?$/.exec(t);
  if (!m) return null;
  return Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0'));
}

/** "2.5" → 2500 milésimas. PIEZA solo enteros; PESO/FRACCION hasta 3 decimales. null si no es válida. */
export function leerCantidad(texto: string, tipo: TipoVenta): number | null {
  const t = texto.replace(/[,\s]/g, '');
  const m = (tipo === 'PIEZA' ? /^(\d{1,7})$/ : /^(\d{1,7})(?:\.(\d{0,3}))?$/).exec(t);
  if (!m) return null;
  return Number(m[1]) * 1000 + Number((m[2] ?? '').padEnd(3, '0'));
}

/** Centavos → texto para un campo de captura ("1234.50"). */
export function dineroParaCampo(centavos: number): string {
  const c = Math.round(centavos);
  return `${Math.floor(c / 100)}.${String(c % 100).padStart(2, '0')}`;
}

/** Milésimas → texto para un campo de captura ("2.5" / "3"). */
export function cantidadParaCampo(milesimas: number): string {
  const m = Math.round(milesimas);
  if (m % 1000 === 0) return String(m / 1000);
  return `${Math.floor(m / 1000)}.${String(m % 1000).padStart(3, '0')}`.replace(/0+$/, '');
}
