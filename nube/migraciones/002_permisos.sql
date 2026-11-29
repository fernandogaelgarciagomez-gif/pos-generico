-- 002 — Cerrar permisos que Supabase deja por defecto. Fase 11.
-- En pos-pruebas, después de la 001, quedaban:
--   anon:          REFERENCES, TRIGGER, TRUNCATE en esquema_version (se creó después del REVOKE de la 001 y heredó
--                  los permisos por defecto del esquema).
--   authenticated: REFERENCES, TRIGGER, TRUNCATE en todas las tablas. TRUNCATE vacía una tabla sin pasar por RLS.
-- La API de Supabase (PostgREST) no permite TRUNCATE, pero no se deja abierto.
-- Queda: anon sin nada; authenticated solo SELECT/INSERT/UPDATE (y las reglas por fila deciden qué renglones).

REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon;
REVOKE TRUNCATE, REFERENCES, TRIGGER, DELETE ON ALL TABLES IN SCHEMA public FROM authenticated;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM anon, authenticated;

-- Tablas futuras (migraciones 003+): sin permisos por defecto; cada migración da los suyos.
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM anon, authenticated;
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON SEQUENCES FROM anon, authenticated;

INSERT INTO public.esquema_version (version) VALUES (2);
