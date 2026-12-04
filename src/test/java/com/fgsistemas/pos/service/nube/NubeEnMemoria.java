package com.fgsistemas.pos.service.nube;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Nube de mentiras para las pruebas: imita lo que importa del esquema de Supabase (nube/migraciones):
 * upsert por llave, gana el último cambio, número de cambio del servidor, código/nombre únicos, llaves foráneas,
 * cada tienda solo ve y escribe lo suyo, y "sin internet".
 */
class NubeEnMemoria {

    static final Set<String> GLOBALES = Set.of("categorias", "productos", "tiendas");
    static final Map<String, String> FK = Map.of("turno_id", "turnos", "venta_id", "ventas", "producto_id",
            "productos", "cliente_id", "clientes", "entrada_id", "entradas_mercancia", "salida_id", "salidas",
            "devolucion_id", "devoluciones", "categoria_id", "categorias");

    final Map<String, Map<String, Map<String, Object>>> tablas = new HashMap<>();
    /** correo → tienda (cuentas de caja) */
    final Map<String, String> cuentas = new HashMap<>();
    long cambio;
    boolean sinInternet;
    int peticiones;

    void tienda(String id, String nombre, String correoCaja) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("id", id);
        t.put("nombre", nombre);
        tabla("tiendas").put(id, t);
        cuentas.put(correoCaja, id);
    }

    Map<String, Map<String, Object>> tabla(String nombre) {
        return tablas.computeIfAbsent(nombre, k -> new LinkedHashMap<>());
    }

    List<Map<String, Object>> filas(String nombre) {
        return new ArrayList<>(tabla(nombre).values());
    }

    /** Cambio hecho desde la web por el dueño (sin reglas de tienda). */
    synchronized void comoDueno(String tabla, Map<String, Object> fila, String llaves) throws NubeException {
        aplicar(tabla, List.of(fila), llaves, null);
    }

    NubeService.Fabrica fabrica() {
        return (url, llave, refresh, alRenovar) -> new Cliente(refresh == null ? null : refresh.substring(2),
                alRenovar);
    }

    /** Cliente de una caja; la tienda sale de su sesión (refresh token "r-<tienda>"). */
    final class Cliente implements Nube {
        private String tienda;
        private final Consumer<String> alRenovar;

        Cliente(String tienda, Consumer<String> alRenovar) {
            this.tienda = tienda;
            this.alRenovar = alRenovar;
        }

        @Override
        public Sesion iniciarSesion(String correo, String contrasena) throws NubeException {
            red();
            String t = cuentas.get(correo);
            if (t == null || !"secreta".equals(contrasena)) {
                throw new NubeException("Correo o contraseña incorrectos.", 400, "invalid_credentials");
            }
            tienda = t;
            alRenovar.accept("r-" + t);
            return new Sesion("u-" + t, "a-" + t, "r-" + t);
        }

        @Override
        public List<Map<String, Object>> consultar(String nombre, String filtros) throws NubeException {
            red();
            synchronized (NubeEnMemoria.this) {
                if (nombre.equals("perfiles")) {
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("rol", "TIENDA");
                    p.put("tienda_id", tienda);
                    return List.of(p);
                }
                List<Map<String, Object>> r = new ArrayList<>();
                int limite = Integer.MAX_VALUE;
                List<String[]> condiciones = new ArrayList<>();
                for (String parte : filtros.split("&")) {
                    String[] kv = parte.split("=", 2);
                    switch (kv[0]) {
                        case "select", "order" -> { }
                        case "limit" -> limite = Integer.parseInt(kv[1]);
                        default -> condiciones.add(new String[]{kv[0], kv[1].substring(0, kv[1].indexOf('.')),
                                kv[1].substring(kv[1].indexOf('.') + 1)});
                    }
                }
                List<Map<String, Object>> todas = filas(nombre);
                todas.sort(Comparator.comparingLong(f -> ((Number) f.getOrDefault("cambio", 0L)).longValue()));
                for (Map<String, Object> f : todas) {
                    if (!GLOBALES.contains(nombre) && !tienda.equals(f.get("tienda_id"))) {
                        continue;   // RLS
                    }
                    boolean pasa = true;
                    for (String[] c : condiciones) {
                        Object v = f.get(c[0]);
                        pasa &= switch (c[1]) {
                            case "eq" -> v != null && v.toString().equals(c[2]);
                            case "gt" -> v != null && ((Number) v).longValue() > Long.parseLong(c[2]);
                            default -> throw new IllegalArgumentException("Filtro no soportado: " + c[1]);
                        };
                    }
                    if (pasa && r.size() < limite) {
                        r.add(new LinkedHashMap<>(f));
                    }
                }
                return r;
            }
        }

        @Override
        public void guardar(String nombre, List<Map<String, Object>> filas, String llaves) throws NubeException {
            red();
            synchronized (NubeEnMemoria.this) {
                aplicar(nombre, filas, llaves, tienda);
            }
        }

        private void red() throws NubeException {
            peticiones++;
            if (sinInternet) {
                throw new NubeException("Sin conexión con la nube (¿hay internet?).", 0, "");
            }
            if (tienda == null && cuentas.isEmpty()) {
                throw new NubeException("sin sesión", 401, "sesion_vencida");
            }
        }
    }

    private void aplicar(String nombre, List<Map<String, Object>> filas, String llaves, String tienda)
            throws NubeException {
        if (nombre.equals("latidos")) {   // migración 003: sin actualizado_en ni cambio; la hora la pone el servidor
            for (Map<String, Object> f : filas) {
                if (tienda != null && !tienda.equals(f.get("tienda_id"))) {
                    throw new NubeException("new row violates row-level security policy", 403, "42501");
                }
                Map<String, Object> nueva = new LinkedHashMap<>(f);
                nueva.put("visto_en", java.time.Instant.now().toString());
                tabla(nombre).put(f.get("tienda_id").toString(), nueva);
            }
            return;
        }
        String[] ks = llaves.split(",");
        // Se valida todo el lote antes de aplicar (PostgREST es todo o nada).
        for (Map<String, Object> f : filas) {
            if (tienda != null && !GLOBALES.contains(nombre) && !tienda.equals(f.get("tienda_id"))) {
                throw new NubeException("new row violates row-level security policy", 403, "42501");
            }
            for (Map.Entry<String, String> fk : FK.entrySet()) {
                Object v = f.get(fk.getKey());
                if (v != null && !(nombre.equals("productos") && fk.getKey().equals("producto_id"))
                        && !tabla(fk.getValue()).containsKey(v.toString())
                        && !(fk.getValue().equals(nombre) && ks.length == 1 && f.get("id").equals(v))) {
                    throw new NubeException("violates foreign key " + fk.getKey() + " en " + nombre, 409, "23503");
                }
            }
            String unica = nombre.equals("productos") ? "codigo" : nombre.equals("categorias") ? "nombre" : null;
            if (unica != null) {
                for (Map<String, Object> otra : tabla(nombre).values()) {
                    if (otra.get(unica).equals(f.get(unica)) && !otra.get("id").equals(f.get("id"))) {
                        throw new NubeException("duplicate key value violates unique constraint " + unica, 409,
                                "23505");
                    }
                }
            }
            if (f.get("actualizado_en") == null) {
                throw new NubeException("actualizado_en nulo en " + nombre, 400, "23502");
            }
        }
        for (Map<String, Object> f : filas) {
            StringBuilder compuesta = new StringBuilder();
            for (String k : ks) {
                compuesta.append(f.get(k.trim())).append('|');
            }
            String llave = ks.length == 1 ? f.get(ks[0]).toString() : compuesta.toString();
            Map<String, Object> actual = tabla(nombre).get(llave);
            if (actual != null && Sincronizador.masNuevo(String.valueOf(actual.get("actualizado_en")),
                    String.valueOf(f.get("actualizado_en")))) {
                continue;   // gana el último cambio
            }
            Map<String, Object> nueva = new LinkedHashMap<>(actual == null ? Map.of() : actual);
            nueva.putAll(f);
            nueva.put("cambio", ++cambio);
            tabla(nombre).put(llave, nueva);
        }
    }
}
