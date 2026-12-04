import { createClient } from '@supabase/supabase-js';

const url = import.meta.env.VITE_SUPABASE_URL as string;
const llave = import.meta.env.VITE_SUPABASE_LLAVE as string;

if (!url || !llave) {
  throw new Error('Faltan VITE_SUPABASE_URL y VITE_SUPABASE_LLAVE (archivos .env.pruebas / .env.produccion).');
}

export const AMBIENTE = (import.meta.env.VITE_AMBIENTE as string) || 'pruebas';

export const supabase = createClient(url, llave, {
  auth: { persistSession: true, autoRefreshToken: true, storageKey: `pos-dueno-${AMBIENTE}` },
});
