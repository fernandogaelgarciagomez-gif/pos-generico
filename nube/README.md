# Nube (Supabase)

Base de datos en la nube que junta las tiendas y alimenta la web del dueño. Plan general en
`docs/07-multitienda-y-nube.md`.

| Carpeta / archivo | Qué es |
|---|---|
| `migraciones/NNN_*.sql` | Esquema de la nube, en orden. Cada una se aplica **una sola vez** en el SQL Editor de Supabase. Nunca editar una ya aplicada: agregar la siguiente. |
| `pruebas/` | Pruebas del esquema con PGlite (Postgres real dentro de Node; no se instala nada). `cd nube/pruebas && npm install && npm test` |
| `CUENTAS.md` | Crear los proyectos, tiendas y cuentas (dueño y una por caja). |
| `RESPALDOS.md` + `respaldos/respaldo-semanal.yml` | Respaldo semanal automático (repo privado `pos-respaldos`) y cómo restaurar. |
| `probar-dos-cajas.ps1` | Abre dos cajas en esta PC ("centro" y "norte", datos en `%LOCALAPPDATA%\FGSistemas\POS-pruebas-nube\`) para probar la sincronización. El acceso del admin de prueba de Norte está en `norte\ACCESO-PRUEBA.txt` de esa carpeta; `-Reiniciar` empieza de cero (las cajas ya vinculadas seguirían en la nube). |

## Reglas del esquema (resumen)
- Llave = uuid de la caja. Dinero en centavos y cantidades en milésimas (`bigint`).
- `actualizado_en` (lo pone quien hizo el cambio): un cambio más viejo que el guardado se ignora.
- `cambio` (lo pone el servidor, siempre crece): las cajas bajan lo que tenga `cambio` mayor al último que vieron.
- RLS: el dueño lee todo y edita catálogo y precios; cada caja lee y escribe solo su tienda, más el catálogo común y
  sus traspasos. Nadie borra. Sin acceso anónimo.
- En la caja, el "cambio" entregado al cliente se llama aquí `venta_pagos.cambio_entregado`.
- Cada migración nueva debe dar sus permisos (`GRANT … TO authenticated`) y activar RLS en sus tablas, y agregar
  su prueba en `pruebas/`.

## Proyectos
| Proyecto | URL | Llave publishable (pública) | Estado |
|---|---|---|---|
| `pos-pruebas` | `https://niopjydvixspdommgeqt.supabase.co` | `sb_publishable_lqyXUz39UuO02tubGQxq6g_a7zCJOxM` | Migraciones 001–003 (la 003 el 29/11/2026; las dos cajas ya mandan latido); tiendas Centro y Norte; dueño + 2 cajas. Las dos cajas de prueba (`probar-dos-cajas.ps1`) están vinculadas y con datos de prueba: Centro = copia de la base de la PC del desarrollador; Norte = nueva, con Chicle a $3.50 (29/11/2026) |
| `pos-produccion` | `https://hyscjmgaghhtzrdgaehg.supabase.co` | `sb_publishable_7XnQaMkga2SU7K-QvHFUhQ_dJSrQXIv` | Creado el 05/12/2026 (Americas, us-west-2). Migraciones 001–003; registro público desactivado. Para hacerle lugar en el plan gratis (máximo 2 proyectos activos) se pausó el proyecto `focusgym` de otra organización |

La llave **secret** nunca va aquí ni en la caja ni en la web. Las contraseñas de las cuentas las guarda el desarrollador.
