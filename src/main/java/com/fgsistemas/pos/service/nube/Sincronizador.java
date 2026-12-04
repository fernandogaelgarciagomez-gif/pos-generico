package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.config.Database;
import com.fgsistemas.pos.util.Fechas;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Una vuelta de sincronización entre esta caja y la nube (docs/07-multitienda-y-nube.md, Fase 12).
 * <ol>
 *   <li><b>Baja</b> el catálogo común (categorías, productos) y los precios de esta tienda. Empareja por nombre de
 *       categoría y por código de producto: si ya existía aquí con otro uuid, adopta el de la nube.</li>
 *   <li><b>Sube</b> todo lo que tenga {@code sync_pendiente = 1}, en orden (lo que otros renglones necesitan va
 *       primero), por lotes. Cada renglón se marca como subido solo si no cambió mientras se subía.</li>
 * </ol>
 * Gana el último cambio en los dos sentidos. Los traspasos se agregan en la Fase 14.
 */
public class Sincronizador {

    /** Resultado de una vuelta. */
    public record Resultado(int subidos, int bajados, long pendientes) {
    }

    private static final Logger LOG = Logger.getLogger(Sincronizador.class.getName());
    static final int LOTE = 500;
    private static final int PAGINA = 1000;
    private static final String NUNCA = "1970-01-01T00:00:00Z";
    /** Mismo formato que los triggers de la V4 ("2026-11-29T18:42:43.123Z"). */
    private static final DateTimeFormatter UTC_MS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withZone(java.time.ZoneOffset.UTC);
    /** Columnas con fecha local (sin zona) que se suben como timestamptz. */
    private static final Set<String> FECHAS_LOCALES = Set.of("fecha", "abierto_en", "cerrado_en", "cancelada_en");
    private static final Set<String> BOOLEANAS = Set.of("activo");

    /** Tablas que sube la caja, en orden; cada consulta da {@code _id}, {@code _ts} y las columnas de la nube. */
    static final List<Subida> SUBIDAS = List.of(
            new Subida("clientes", "clientes",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, x.nombre, x.saldo, x.activo, "
                            + "x.actualizado_en FROM clientes x"),
            new Subida("turnos", "turnos",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, u.nombre AS cajero, x.abierto_en, "
                            + "x.fondo_inicial, x.cerrado_en, x.estado, x.actualizado_en "
                            + "FROM turnos x JOIN usuarios u ON u.id = x.usuario_id"),
            new Subida("ventas", "ventas",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, x.folio, t.uuid AS turno_id, "
                            + "u.nombre AS cajero, cl.uuid AS cliente_id, x.subtotal, x.descuento, x.total, x.estado, "
                            + "x.fecha, x.cancelada_en, uc.nombre AS cancelada_por, ua.nombre AS autorizada_por, "
                            + "x.motivo_cancelacion, x.actualizado_en FROM ventas x "
                            + "JOIN turnos t ON t.id = x.turno_id JOIN usuarios u ON u.id = x.usuario_id "
                            + "LEFT JOIN clientes cl ON cl.id = x.cliente_id "
                            + "LEFT JOIN usuarios uc ON uc.id = x.cancelada_por "
                            + "LEFT JOIN usuarios ua ON ua.id = x.autorizada_por"),
            new Subida("venta_detalle", "venta_detalle",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, v.uuid AS venta_id, "
                            + "p.uuid AS producto_id, x.cantidad, x.precio_unitario, x.costo_unitario, x.importe, "
                            + "x.actualizado_en FROM venta_detalle x JOIN ventas v ON v.id = x.venta_id "
                            + "JOIN productos p ON p.id = x.producto_id"),
            new Subida("venta_pagos", "venta_pagos",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, v.uuid AS venta_id, x.metodo, "
                            + "x.monto, x.recibido, x.cambio AS cambio_entregado, x.referencia, x.actualizado_en "
                            + "FROM venta_pagos x JOIN ventas v ON v.id = x.venta_id"),
            new Subida("abonos", "abonos",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, cl.uuid AS cliente_id, "
                            + "t.uuid AS turno_id, u.nombre AS cajero, x.monto, x.metodo, x.saldo_anterior, "
                            + "x.saldo_nuevo, x.fecha, x.notas, x.actualizado_en FROM abonos x "
                            + "JOIN clientes cl ON cl.id = x.cliente_id JOIN turnos t ON t.id = x.turno_id "
                            + "JOIN usuarios u ON u.id = x.usuario_id"),
            new Subida("entradas_mercancia", "entradas_mercancia",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, u.nombre AS cajero, x.proveedor, "
                            + "x.factura, x.notas, x.total_costo, x.fecha, x.actualizado_en FROM entradas_mercancia x "
                            + "JOIN usuarios u ON u.id = x.usuario_id"),
            new Subida("entrada_detalle", "entrada_detalle",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, e.uuid AS entrada_id, "
                            + "p.uuid AS producto_id, x.cantidad, x.costo_unitario, x.actualizado_en "
                            + "FROM entrada_detalle x JOIN entradas_mercancia e ON e.id = x.entrada_id "
                            + "JOIN productos p ON p.id = x.producto_id"),
            new Subida("salidas", "salidas",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, t.uuid AS turno_id, "
                            + "u.nombre AS cajero, x.motivo, x.fecha, x.actualizado_en FROM salidas x "
                            + "LEFT JOIN turnos t ON t.id = x.turno_id JOIN usuarios u ON u.id = x.usuario_id"),
            new Subida("salida_detalle", "salida_detalle",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, s.uuid AS salida_id, "
                            + "p.uuid AS producto_id, x.cantidad, x.costo_unitario, x.precio_unitario, "
                            + "x.actualizado_en FROM salida_detalle x JOIN salidas s ON s.id = x.salida_id "
                            + "JOIN productos p ON p.id = x.producto_id"),
            new Subida("devoluciones", "devoluciones",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, v.uuid AS venta_id, "
                            + "t.uuid AS turno_id, u.nombre AS cajero, ua.nombre AS autorizada_por, x.motivo, x.total, "
                            + "x.fecha, x.actualizado_en FROM devoluciones x JOIN ventas v ON v.id = x.venta_id "
                            + "JOIN turnos t ON t.id = x.turno_id JOIN usuarios u ON u.id = x.usuario_id "
                            + "LEFT JOIN usuarios ua ON ua.id = x.autorizada_por"),
            new Subida("devolucion_detalle", "devolucion_detalle",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, d.uuid AS devolucion_id, "
                            + "p.uuid AS producto_id, x.cantidad, x.importe, x.costo_unitario, x.actualizado_en "
                            + "FROM devolucion_detalle x JOIN devoluciones d ON d.id = x.devolucion_id "
                            + "JOIN productos p ON p.id = x.producto_id"),
            new Subida("movimientos_caja", "movimientos_caja",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, t.uuid AS turno_id, "
                            + "u.nombre AS cajero, x.tipo, x.monto, x.concepto, x.fecha, x.actualizado_en "
                            + "FROM movimientos_caja x JOIN turnos t ON t.id = x.turno_id "
                            + "JOIN usuarios u ON u.id = x.usuario_id"),
            new Subida("movimientos_inventario", "movimientos_inventario",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, p.uuid AS producto_id, x.tipo, "
                            + "x.cantidad, x.stock_resultante, CASE "
                            + "WHEN x.tipo IN ('VENTA','CANCELACION') THEN (SELECT uuid FROM ventas WHERE id = x.referencia_id) "
                            + "WHEN x.tipo = 'ENTRADA' THEN (SELECT uuid FROM entradas_mercancia WHERE id = x.referencia_id) "
                            + "WHEN x.tipo = 'DEVOLUCION' THEN (SELECT uuid FROM devoluciones WHERE id = x.referencia_id) "
                            + "WHEN x.tipo = 'SALIDA' THEN (SELECT uuid FROM salidas WHERE id = x.referencia_id) "
                            + "WHEN x.tipo LIKE 'TRASPASO%' THEN (SELECT uuid FROM traspasos WHERE id = x.referencia_id) "
                            + "END AS referencia_id, u.nombre AS cajero, x.motivo, x.fecha, x.actualizado_en "
                            + "FROM movimientos_inventario x JOIN productos p ON p.id = x.producto_id "
                            + "JOIN usuarios u ON u.id = x.usuario_id"),
            new Subida("cortes", "cortes",
                    "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, t.uuid AS turno_id, "
                            + "u.nombre AS cajero, x.fecha, x.fondo_inicial, x.ventas_efectivo, x.ventas_tarjeta, "
                            + "x.ventas_transferencia, x.ventas_fiado, x.abonos_efectivo, x.abonos_otros, "
                            + "x.entradas_caja, x.retiros_caja, x.efectivo_esperado, x.efectivo_contado, x.diferencia, "
                            + "x.num_ventas, x.num_canceladas, x.ganancia_estimada, x.notas, x.actualizado_en "
                            + "FROM cortes x JOIN turnos t ON t.id = x.turno_id JOIN usuarios u ON u.id = x.usuario_id"));

    /** Una tabla local que se sube tal cual a una tabla de la nube con la columna tienda_id. */
    record Subida(String local, String nube, String consulta) {
    }

    private final Nube nube;
    private final ZoneId zona;

    public Sincronizador(Nube nube) {
        this(nube, Fechas.reloj().getZone());
    }

    Sincronizador(Nube nube, ZoneId zona) {
        this.nube = nube;
        this.zona = zona;
    }

    /** Baja y luego sube. Si la nube rechaza un código o nombre repetido, vuelve a bajar (para emparejar) y reintenta. */
    public Resultado sincronizar() throws NubeException, SQLException {
        String tienda = tiendaUuid();
        int bajados = bajar(tienda);
        int subidos;
        try {
            subidos = subir(tienda);
        } catch (NubeException e) {
            if (!e.esDuplicado()) {
                throw e;
            }
            bajados += bajar(tienda);
            subidos = subir(tienda);
        }
        long pendientes = pendientes();
        latido(tienda, pendientes);
        return new Resultado(subidos, bajados, pendientes);
    }

    /**
     * Avisa a la nube que esta caja terminó una vuelta (tabla {@code latidos}, migración 003): la web muestra
     * "Actualizado hace X min" y calcula "hoy" con la zona horaria de esta PC. La hora la pone el servidor.
     * Si falla (p. ej. una nube sin la 003), la vuelta no se pierde: solo se anota en el log.
     */
    void latido(String tienda, long pendientes) {
        Map<String, Object> fila = new LinkedHashMap<>();
        fila.put("tienda_id", tienda);
        fila.put("pendientes", pendientes);
        fila.put("zona_horaria", zona.getId());
        fila.put("version_caja", com.fgsistemas.pos.config.AppConfig.version());
        try {
            nube.guardar("latidos", List.of(fila), "tienda_id");
        } catch (NubeException | RuntimeException e) {
            LOG.log(Level.WARNING, "No se pudo avisar el latido a la nube", e);
        }
    }

    /** Renglones que faltan por subir. */
    public static long pendientes() throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT 0");
        for (String t : tablasQueSeSuben()) {
            sql.append(" + (SELECT count(*) FROM ").append(t).append(" WHERE sync_pendiente = 1)");
        }
        try (Connection c = Database.conectar(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql.toString())) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    static List<String> tablasQueSeSuben() {
        List<String> t = new ArrayList<>(List.of("categorias", "productos"));
        SUBIDAS.forEach(s -> t.add(s.local()));
        return t;
    }

    private static String tiendaUuid() throws SQLException {
        try (Connection c = Database.conectar(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid FROM tienda WHERE id = 1")) {
            if (!rs.next()) {
                throw new SQLException("Falta la tienda (migración V4)");
            }
            return rs.getString(1);
        }
    }

    // ================================================================== bajar

    int bajar(String tienda) throws NubeException, SQLException {
        int n = bajarTabla("categorias", "select=id,nombre,actualizado_en,cambio", this::aplicarCategoria);
        n += bajarTabla("productos", "select=id,codigo,nombre,categoria_id,tipo_venta,unidad,actualizado_en,cambio",
                this::aplicarProducto);
        n += bajarTabla("producto_tienda", "select=producto_id,precio_venta,costo,stock_minimo,activo,actualizado_en,"
                + "cambio&tienda_id=eq." + tienda, this::aplicarPrecio);
        return n;
    }

    @FunctionalInterface
    private interface Aplicador {
        boolean aplicar(Connection c, Map<String, Object> fila) throws SQLException;
    }

    private int bajarTabla(String tabla, String select, Aplicador aplicador) throws NubeException, SQLException {
        int aplicados = 0;
        while (true) {
            long cursor = cursor(tabla);
            List<Map<String, Object>> filas = nube.consultar(tabla,
                    select + "&cambio=gt." + cursor + "&order=cambio.asc&limit=" + PAGINA);
            if (filas.isEmpty()) {
                return aplicados;
            }
            aplicados += Database.enTransaccion(c -> {
                int n = 0;
                long max = cursor;
                for (Map<String, Object> f : filas) {
                    if (aplicador.aplicar(c, f)) {
                        n++;
                    }
                    max = Math.max(max, numero(f.get("cambio")));
                }
                guardarCursor(c, tabla, max);
                return n;
            });
            if (filas.size() < PAGINA) {
                return aplicados;
            }
        }
    }

    private boolean aplicarCategoria(Connection c, Map<String, Object> f) throws SQLException {
        String uuid = texto(f.get("id"));
        String nombre = texto(f.get("nombre"));
        String ts = deNube(f.get("actualizado_en"));
        Long local = idPor(c, "SELECT id FROM categorias WHERE uuid = ?", uuid);
        if (local == null) {
            Long mismoNombre = idPor(c, "SELECT id FROM categorias WHERE nombre = ?", nombre);
            if (mismoNombre != null) {   // la misma categoría, dada de alta aquí antes de vincular: adopta el uuid
                ejecutar(c, "UPDATE categorias SET uuid = ?, actualizado_en = ?, sync_pendiente = 0 WHERE id = ?",
                        uuid, ts, mismoNombre);
                return true;
            }
            ejecutar(c, "INSERT INTO categorias (nombre, uuid, actualizado_en, sync_pendiente) VALUES (?, ?, ?, 0)",
                    nombre, uuid, ts);
            return true;
        }
        if (!masNuevo(ts, valor(c, "SELECT actualizado_en FROM categorias WHERE id = ?", local))) {
            return false;
        }
        ejecutar(c, "UPDATE categorias SET nombre = ?, actualizado_en = ?, sync_pendiente = 0 WHERE id = ?",
                nombre, ts, local);
        return true;
    }

    private boolean aplicarProducto(Connection c, Map<String, Object> f) throws SQLException {
        String uuid = texto(f.get("id"));
        String codigo = texto(f.get("codigo"));
        String ts = deNube(f.get("actualizado_en"));
        Long categoria = f.get("categoria_id") == null ? null
                : idPor(c, "SELECT id FROM categorias WHERE uuid = ?", texto(f.get("categoria_id")));
        Long local = idPor(c, "SELECT id FROM productos WHERE uuid = ?", uuid);
        if (local == null) {
            Long mismoCodigo = idPor(c, "SELECT id FROM productos WHERE codigo = ?", codigo);
            if (mismoCodigo == null) {
                // Producto nuevo para esta tienda: llega sin precio, sin stock e INACTIVO, para que no se venda en $0.
                // DECISION: se activa cuando el dueño le pone precio para esta tienda (web) o el admin en la caja.
                ejecutar(c, "INSERT INTO productos (codigo, nombre, categoria_id, precio_venta, costo, stock, "
                                + "stock_minimo, tipo_venta, unidad, activo, creado_en, uuid, actualizado_en, "
                                + "sync_pendiente, cat_actualizado_en, precio_actualizado_en) "
                                + "VALUES (?, ?, ?, 0, 0, 0, (SELECT COALESCE((SELECT stock_minimo_default FROM negocio "
                                + "WHERE id = 1), 5000)), ?, ?, 0, ?, ?, ?, 0, ?, ?)",
                        codigo, texto(f.get("nombre")), categoria, texto(f.get("tipo_venta")), texto(f.get("unidad")),
                        Fechas.ahoraTexto(), uuid, ahora(), ts, NUNCA);
                return true;
            }
            // El mismo producto, dado de alta aquí antes de vincular: adopta el uuid de la nube y se vuelve a subir
            // (para que suba el precio y el stock de esta tienda).
            ejecutar(c, "UPDATE productos SET uuid = ?, actualizado_en = ?, sync_pendiente = 1 WHERE id = ?",
                    uuid, ahora(), mismoCodigo);
            local = mismoCodigo;
        }
        if (!masNuevo(ts, valor(c, "SELECT cat_actualizado_en FROM productos WHERE id = ?", local))) {
            return false;
        }
        ejecutar(c, "UPDATE productos SET codigo = ?, nombre = ?, categoria_id = ?, tipo_venta = ?, unidad = ?, "
                        + "cat_actualizado_en = ?, actualizado_en = ?, sync_pendiente = sync_pendiente WHERE id = ?",
                codigo, texto(f.get("nombre")), categoria, texto(f.get("tipo_venta")), texto(f.get("unidad")), ts,
                ahora(), local);
        return true;
    }

    private boolean aplicarPrecio(Connection c, Map<String, Object> f) throws SQLException {
        Long local = idPor(c, "SELECT id FROM productos WHERE uuid = ?", texto(f.get("producto_id")));
        String ts = deNube(f.get("actualizado_en"));
        if (local == null || !masNuevo(ts, valor(c, "SELECT precio_actualizado_en FROM productos WHERE id = ?",
                local))) {
            return false;
        }
        ejecutar(c, "UPDATE productos SET precio_venta = ?, costo = ?, stock_minimo = ?, activo = ?, "
                        + "precio_actualizado_en = ?, actualizado_en = ?, sync_pendiente = sync_pendiente WHERE id = ?",
                numero(f.get("precio_venta")), numero(f.get("costo")), numero(f.get("stock_minimo")),
                Boolean.TRUE.equals(f.get("activo")) ? 1 : 0, ts, ahora(), local);
        return true;
    }

    // ================================================================== subir

    int subir(String tienda) throws NubeException, SQLException {
        int n = subirCategorias();
        n += subirProductos(tienda);
        for (Subida s : SUBIDAS) {
            n += subirTabla(s, tienda);
        }
        return n;
    }

    private int subirCategorias() throws NubeException, SQLException {
        return subirPorLotes("categorias", "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, x.nombre, "
                + "x.actualizado_en FROM categorias x", filas -> nube.guardar("categorias", filas, "id"), null);
    }

    private int subirProductos(String tienda) throws NubeException, SQLException {
        return subirPorLotes("productos", "SELECT x.id AS _id, x.actualizado_en AS _ts, x.uuid AS id, x.codigo, "
                + "x.nombre, c.uuid AS categoria_id, x.tipo_venta, x.unidad, x.cat_actualizado_en, x.precio_venta, "
                + "x.costo, x.stock_minimo, x.activo, x.precio_actualizado_en, x.stock, x.actualizado_en "
                + "FROM productos x LEFT JOIN categorias c ON c.id = x.categoria_id", filas -> {
                    List<Map<String, Object>> catalogo = new ArrayList<>();
                    List<Map<String, Object>> precios = new ArrayList<>();
                    List<Map<String, Object>> existencias = new ArrayList<>();
                    for (Map<String, Object> f : filas) {
                        Map<String, Object> p = new LinkedHashMap<>();
                        for (String k : List.of("id", "codigo", "nombre", "categoria_id", "tipo_venta", "unidad")) {
                            p.put(k, f.get(k));
                        }
                        p.put("actualizado_en", f.get("cat_actualizado_en"));
                        catalogo.add(p);
                        Map<String, Object> pt = new LinkedHashMap<>();
                        pt.put("producto_id", f.get("id"));
                        pt.put("tienda_id", tienda);
                        for (String k : List.of("precio_venta", "costo", "stock_minimo", "activo")) {
                            pt.put(k, f.get(k));
                        }
                        pt.put("actualizado_en", f.get("precio_actualizado_en"));
                        precios.add(pt);
                        Map<String, Object> ex = new LinkedHashMap<>();
                        ex.put("producto_id", f.get("id"));
                        ex.put("tienda_id", tienda);
                        ex.put("stock", f.get("stock"));
                        ex.put("actualizado_en", f.get("actualizado_en"));
                        existencias.add(ex);
                    }
                    nube.guardar("productos", catalogo, "id");
                    nube.guardar("producto_tienda", precios, "producto_id,tienda_id");
                    nube.guardar("existencias", existencias, "producto_id,tienda_id");
                }, null);
    }

    private int subirTabla(Subida s, String tienda) throws NubeException, SQLException {
        return subirPorLotes(s.local(), s.consulta(), filas -> nube.guardar(s.nube(), filas, "id"), tienda);
    }

    @FunctionalInterface
    private interface Envio {
        void enviar(List<Map<String, Object>> filas) throws NubeException;
    }

    /**
     * Sube los pendientes de {@code tablaLocal} en lotes. {@code consulta} debe empezar con {@code _id} y {@code _ts}
     * (para marcar) y no llevar WHERE (se agrega {@code sync_pendiente = 1}). Si {@code tienda} no es nulo, se agrega
     * la columna tienda_id a cada renglón.
     */
    private int subirPorLotes(String tablaLocal, String consulta, Envio envio, String tienda)
            throws NubeException, SQLException {
        int total = 0;
        long desde = 0;
        String sql = consulta + " WHERE x.sync_pendiente = 1 AND x.id > ? ORDER BY x.id LIMIT " + LOTE;
        while (true) {
            List<Map<String, Object>> filas = new ArrayList<>();
            List<Object[]> marcas = new ArrayList<>();
            try (Connection c = Database.conectar(); PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setLong(1, desde);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData md = rs.getMetaData();
                    while (rs.next()) {
                        Map<String, Object> f = new LinkedHashMap<>();
                        if (tienda != null) {
                            f.put("tienda_id", tienda);
                        }
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            String col = md.getColumnLabel(i);
                            if (!col.startsWith("_")) {
                                f.put(col, aNube(col, rs.getObject(i)));
                            }
                        }
                        filas.add(f);
                        marcas.add(new Object[]{rs.getLong("_id"), rs.getString("_ts")});
                    }
                }
            }
            if (filas.isEmpty()) {
                return total;
            }
            envio.enviar(filas);
            Database.enTransaccion(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE " + tablaLocal
                        + " SET sync_pendiente = 0 WHERE id = ? AND actualizado_en = ?")) {
                    for (Object[] m : marcas) {
                        ps.setLong(1, (Long) m[0]);
                        ps.setString(2, (String) m[1]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                return null;
            });
            total += filas.size();
            desde = (Long) marcas.get(marcas.size() - 1)[0];
            if (filas.size() < LOTE) {
                return total;
            }
        }
    }

    private Object aNube(String columna, Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Integer i) {
            v = i.longValue();
        }
        if (BOOLEANAS.contains(columna)) {
            return ((Long) v) != 0;
        }
        if (FECHAS_LOCALES.contains(columna) && v instanceof String s) {
            return LocalDateTime.parse(s, Fechas.ISO).atZone(zona).toOffsetDateTime().toString();
        }
        return v;
    }

    // ================================================================== utilidades

    private static long cursor(String tabla) throws SQLException {
        try (Connection c = Database.conectar()) {
            String v = valor(c, "SELECT valor FROM sync_estado WHERE clave = ?", "bajada." + tabla);
            return v == null ? 0 : Long.parseLong(v);
        }
    }

    private static void guardarCursor(Connection c, String tabla, long cambio) throws SQLException {
        ejecutar(c, "INSERT INTO sync_estado (clave, valor) VALUES (?, ?) "
                + "ON CONFLICT (clave) DO UPDATE SET valor = excluded.valor", "bajada." + tabla, Long.toString(cambio));
    }

    /** ¿{@code nube} es más nuevo que {@code local}? (nulo = nunca) */
    static boolean masNuevo(String nube, String local) {
        return instante(nube).isAfter(instante(local));
    }

    static Instant instante(String ts) {
        if (ts == null || ts.isBlank()) {
            return Instant.EPOCH;
        }
        return OffsetDateTime.parse(ts.replace(' ', 'T')).toInstant();
    }

    /** Fecha de la nube ("…+00:00", con microsegundos) en el formato UTC de la caja, sin perder precisión. */
    static String deNube(Object ts) {
        return ts == null ? null : DateTimeFormatter.ISO_INSTANT.format(instante(ts.toString()));
    }

    private static String ahora() {
        return UTC_MS.format(Fechas.reloj().instant());
    }

    private static String texto(Object o) {
        return o == null ? null : o.toString();
    }

    private static long numero(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static Long idPor(Connection c, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    private static String valor(Connection c, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static void ejecutar(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }
}
