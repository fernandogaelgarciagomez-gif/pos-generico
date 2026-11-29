package com.fgsistemas.pos.config;

import com.fgsistemas.pos.dao.TiendaDao;
import com.fgsistemas.pos.model.Tienda;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fase 10: la caja queda lista para varias tiendas (uuid, marcas de sincronización, traspasos). */
class Fase10Test {

    /** Tablas que se sincronizan con la nube (docs/07-multitienda-y-nube.md). */
    static final List<String> SINCRONIZADAS = List.of(
            "categorias", "productos", "clientes", "turnos", "ventas", "venta_detalle", "venta_pagos", "abonos",
            "entradas_mercancia", "entrada_detalle", "movimientos_inventario", "movimientos_caja", "cortes",
            "devoluciones", "devolucion_detalle", "salidas", "salida_detalle", "traspasos", "traspaso_detalle");

    static final Pattern UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    @TempDir
    Path tmp;

    @Test
    void bdNuevaTieneTiendaConUuid() throws Exception {
        Database.inicializar(tmp.resolve("pos.db"));
        try (Connection c = Database.conectar()) {
            Tienda t = new TiendaDao().obtener(c);
            assertTrue(UUID.matcher(t.uuid()).matches(), t.uuid());
            assertEquals("Tienda 1", t.nombre());
            assertEquals(false, t.vinculada());
            new TiendaDao().cambiarNombre(c, "  Centro ");
            assertEquals("Centro", new TiendaDao().obtener(c).nombre());
        }
    }

    @Test
    void altaLlenaUuidYQuedaPendiente() throws Exception {
        Database.inicializar(tmp.resolve("pos.db"));
        try (Connection c = Database.conectar(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO categorias (nombre) VALUES ('Bebidas')");
            st.executeUpdate("INSERT INTO categorias (nombre) VALUES ('Dulces')");
            try (ResultSet rs = st.executeQuery("SELECT uuid, actualizado_en, sync_pendiente FROM categorias")) {
                rs.next();
                String u1 = rs.getString(1);
                assertTrue(UUID.matcher(u1).matches(), u1);
                assertTrue(rs.getString(2).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z"), rs.getString(2));
                assertEquals(1, rs.getInt(3));
                rs.next();
                assertNotEquals(u1, rs.getString(1));
            }
        }
    }

    @Test
    void cambioVuelveAMarcarPendienteYElSincronizadorPuedeLimpiarlo() throws Exception {
        Database.inicializar(tmp.resolve("pos.db"));
        try (Connection c = Database.conectar(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO categorias (nombre) VALUES ('Bebidas')");
            String ts = valor(c, "SELECT actualizado_en FROM categorias");

            // El sincronizador lo sube y lo marca, solo si no cambió mientras tanto.
            assertEquals(1, marcarSubido(c, ts));
            assertEquals("0", valor(c, "SELECT sync_pendiente FROM categorias"));
            assertEquals(ts, valor(c, "SELECT actualizado_en FROM categorias"), "marcar no cuenta como cambio");

            Thread.sleep(5); // actualizado_en tiene milisegundos
            st.executeUpdate("UPDATE categorias SET nombre = 'Refrescos'");
            assertEquals("1", valor(c, "SELECT sync_pendiente FROM categorias"));
            String ts2 = valor(c, "SELECT actualizado_en FROM categorias");
            assertNotEquals(ts, ts2);

            // Con el actualizado_en viejo ya no se marca: el cambio nuevo se volverá a subir.
            assertEquals(0, marcarSubido(c, ts));
            assertEquals("1", valor(c, "SELECT sync_pendiente FROM categorias"));
        }
    }

    @Test
    void loQueBajaDeLaNubeNoQuedaPendiente() throws Exception {
        Database.inicializar(tmp.resolve("pos.db"));
        String uuid = "0b7e3f0e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
        try (Connection c = Database.conectar(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO categorias (nombre, uuid, actualizado_en, sync_pendiente) VALUES "
                    + "('Bebidas', '" + uuid + "', '2026-11-29T10:00:00.000Z', 0)");
            assertEquals(uuid, valor(c, "SELECT uuid FROM categorias"));
            assertEquals("0", valor(c, "SELECT sync_pendiente FROM categorias"));
            // Una actualización bajada de la nube trae su propio actualizado_en.
            st.executeUpdate("UPDATE categorias SET nombre = 'Refrescos', actualizado_en = '2026-11-29T11:00:00.000Z'");
            assertEquals("0", valor(c, "SELECT sync_pendiente FROM categorias"));
            assertEquals("2026-11-29T11:00:00.000Z", valor(c, "SELECT actualizado_en FROM categorias"));
            // uuid repetido: no se duplica
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "INSERT INTO categorias (nombre, uuid) VALUES ('Otra', '" + uuid + "')"));
        }
    }

    @Test
    void kardexAceptaTiposDeTraspaso() throws Exception {
        Database.inicializar(tmp.resolve("pos.db"));
        try (Connection c = Database.conectar(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO usuarios (id, nombre, usuario, password_hash, rol, creado_en) "
                    + "VALUES (1, 'Ana', 'ana', 'x', 'ADMIN', '2026-01-01T00:00:00')");
            st.executeUpdate("INSERT INTO productos (id, codigo, nombre, precio_venta, creado_en) "
                    + "VALUES (1, 'A1', 'Prod', 100, '2026-01-01T00:00:00')");
            for (String tipo : List.of("TRASPASO_SALIDA", "TRASPASO_ENTRADA", "VENTA", "SALIDA")) {
                assertDoesNotThrow(() -> st.executeUpdate("INSERT INTO movimientos_inventario (producto_id, tipo, "
                        + "cantidad, stock_resultante, usuario_id, fecha) VALUES (1, '" + tipo + "', 1000, 1000, 1, "
                        + "'2026-01-01T00:00:00')"));
            }
            assertThrows(SQLException.class, () -> st.executeUpdate("INSERT INTO movimientos_inventario (producto_id, "
                    + "tipo, cantidad, stock_resultante, usuario_id, fecha) VALUES (1, 'OTRO', 1, 1, 1, 'x')"));
            assertEquals("0", valor(c, "SELECT COUNT(*) FROM movimientos_inventario WHERE uuid IS NULL"));

            // traspaso con su detalle
            st.executeUpdate("INSERT INTO traspasos (folio, tienda_origen_uuid, tienda_origen_nombre, "
                    + "tienda_destino_uuid, tienda_destino_nombre, estado, enviado_en, enviado_por) VALUES "
                    + "(1, 'o', 'Centro', 'd', 'Norte', 'ENVIADO', '2026-11-29T10:00:00', 'Ana')");
            st.executeUpdate("INSERT INTO traspaso_detalle (traspaso_id, producto_id, cantidad_enviada, costo_unitario) "
                    + "VALUES (1, 1, 3000, 50)");
            assertNotNull(valor(c, "SELECT uuid FROM traspaso_detalle"));
            assertThrows(SQLException.class, () -> st.executeUpdate("INSERT INTO traspasos (folio, "
                    + "tienda_origen_uuid, tienda_origen_nombre, tienda_destino_uuid, tienda_destino_nombre, estado, "
                    + "enviado_en, enviado_por) VALUES (1, 'o', 'Centro', 'd', 'Norte', 'ENVIADO', 'x', 'Ana')"),
                    "folio repetido de la misma tienda de origen");
        }
    }

    @Test
    void divideTriggerCompleto() {
        List<String> s = Migraciones.dividir("CREATE TABLE a (x TEXT);\n"
                + "CREATE TRIGGER t AFTER INSERT ON a BEGIN\n  UPDATE a SET x = 'b;c';\n  UPDATE a SET x = x;\nEND;\n"
                + "INSERT INTO a VALUES ('z');");
        assertEquals(3, s.size(), s.toString());
        assertTrue(s.get(1).startsWith("CREATE TRIGGER") && s.get(1).endsWith("END"));
    }

    /**
     * Una BD en V3 con datos de todas las tablas pasa a V4 sin cambiar ningún total, y cada renglón queda
     * con uuid único y pendiente de subir (carga inicial).
     */
    @Test
    void migraDeV3aV4SinPerderNada() throws Exception {
        Path archivo = tmp.resolve("v3.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + archivo);
             Statement st = c.createStatement()) {
            st.execute("CREATE TABLE schema_version (version INTEGER NOT NULL)");
            for (String script : List.of("V1__esquema_inicial", "V2__devoluciones", "V3__salidas_sin_cobro")) {
                for (String sql : Migraciones.dividir(leer("/db/" + script + ".sql"))) {
                    st.execute(sql);
                }
            }
            st.execute("INSERT INTO schema_version (version) VALUES (3)");
            for (String sql : DATOS_V3) {
                st.execute(sql);
            }
        }
        String antes;
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + archivo)) {
            antes = huella(c);
        }

        Database.inicializar(archivo);

        try (Connection c = Database.conectar()) {
            assertEquals(Migraciones.versionMasReciente(), Migraciones.versionActual(c));
            assertEquals(antes, huella(c), "los datos no cambian");
            assertEquals("Abarrotes Lupita", new TiendaDao().obtener(c).nombre(), "toma el nombre del negocio");
            for (String t : SINCRONIZADAS) {
                assertEquals(valor(c, "SELECT COUNT(*) FROM " + t), valor(c, "SELECT COUNT(DISTINCT uuid) FROM " + t),
                        "uuid único en " + t);
                assertEquals("0", valor(c, "SELECT COUNT(*) FROM " + t + " WHERE uuid IS NULL OR actualizado_en IS "
                        + "NULL OR sync_pendiente <> 1"), "marcas completas en " + t);
            }
            assertEquals("0", valor(c, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
        }
    }

    /**
     * Migra una COPIA de un pos.db real en V3 (nunca el original) y revisa que no cambie ningún total.
     * Solo corre con {@code mvn test -Dtest=Fase10Test -Dpos.bdReal=C:\ruta\pos.db}.
     */
    @Test
    void migraCopiaDeBdReal() throws Exception {
        String ruta = System.getProperty("pos.bdReal");
        org.junit.jupiter.api.Assumptions.assumeTrue(ruta != null && !ruta.isBlank(), "sin -Dpos.bdReal");
        Path copia = tmp.resolve("real.db");
        java.nio.file.Files.copy(Path.of(ruta), copia);
        String antes;
        java.util.Set<String> tablas;
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + copia)) {
            int v = Migraciones.versionActual(c);
            assertTrue(v >= 1 && v <= 3, "la copia debe estar entre V1 y V3, está en V" + v);
            tablas = tablas(c);
            antes = huella(c, tablas);
        }
        Database.inicializar(copia);
        try (Connection c = Database.conectar()) {
            assertEquals(Migraciones.versionMasReciente(), Migraciones.versionActual(c));
            assertEquals(antes, huella(c, tablas), "los datos no cambian");
            for (String t : SINCRONIZADAS) {
                assertEquals(valor(c, "SELECT COUNT(*) FROM " + t), valor(c, "SELECT COUNT(DISTINCT uuid) FROM " + t),
                        "uuid único en " + t);
            }
            assertEquals("0", valor(c, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
            System.out.println("BD real migrada. Tienda: " + new TiendaDao().obtener(c));
            System.out.print(huella(c, tablas));
        }
    }

    /** Totales que no deben cambiar con la migración. */
    static String huella(Connection c) throws SQLException {
        return huella(c, tablas(c));
    }

    static java.util.Set<String> tablas(Connection c) throws SQLException {
        java.util.Set<String> t = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'")) {
            while (rs.next()) {
                t.add(rs.getString(1));
            }
        }
        return t;
    }

    /** Solo se comparan las tablas de {@code tablas} (las que existían antes de migrar). */
    static String huella(Connection c, java.util.Set<String> tablas) throws SQLException {
        StringBuilder sb = new StringBuilder();
        for (String q : List.of(
                "SELECT COUNT(*), SUM(total), SUM(descuento), group_concat(estado) FROM ventas",
                "SELECT COUNT(*), SUM(importe), SUM(cantidad), SUM(costo_unitario) FROM venta_detalle",
                "SELECT COUNT(*), SUM(monto), group_concat(metodo) FROM venta_pagos",
                "SELECT COUNT(*), SUM(stock), SUM(precio_venta), SUM(costo), group_concat(codigo) FROM productos",
                "SELECT COUNT(*), SUM(saldo), group_concat(nombre) FROM clientes",
                "SELECT COUNT(*), SUM(monto), SUM(saldo_nuevo) FROM abonos",
                "SELECT COUNT(*), SUM(fondo_inicial), group_concat(estado) FROM turnos",
                "SELECT COUNT(*), SUM(efectivo_esperado), SUM(efectivo_contado), SUM(diferencia) FROM cortes",
                "SELECT COUNT(*), SUM(monto), group_concat(tipo) FROM movimientos_caja",
                "SELECT COUNT(*), SUM(cantidad), SUM(stock_resultante), group_concat(id || tipo || fecha) "
                        + "FROM movimientos_inventario",
                "SELECT COUNT(*), SUM(total_costo) FROM entradas_mercancia",
                "SELECT COUNT(*), SUM(cantidad), SUM(costo_unitario) FROM entrada_detalle",
                "SELECT COUNT(*), SUM(total) FROM devoluciones",
                "SELECT COUNT(*), SUM(importe) FROM devolucion_detalle",
                "SELECT COUNT(*), group_concat(motivo) FROM salidas",
                "SELECT COUNT(*), SUM(cantidad) FROM salida_detalle",
                "SELECT COUNT(*), group_concat(nombre) FROM categorias",
                "SELECT COUNT(*) FROM usuarios",
                "SELECT COUNT(*) FROM bitacora")) {
            String tabla = q.replaceFirst("(?s).* FROM ([a-z_]+)$", "$1");
            if (!tablas.contains(tabla)) {
                continue;
            }
            // group_concat no garantiza orden: se lee cada tabla ordenada por id.
            String ordenada = q.replaceFirst("FROM ([a-z_]+)$", "FROM (SELECT * FROM $1 ORDER BY id)");
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(ordenada)) {
                rs.next();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    sb.append(rs.getString(i)).append('|');
                }
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static final List<String> DATOS_V3 = List.of(
            "INSERT INTO negocio (id, nombre) VALUES (1, 'Abarrotes Lupita')",
            "INSERT INTO usuarios VALUES (1, 'Ana', 'ana', 'x', 'ADMIN', 1, '2026-01-01T08:00:00')",
            "INSERT INTO usuarios VALUES (2, 'Beto', 'beto', 'x', 'CAJERO', 1, '2026-01-01T08:00:00')",
            "INSERT INTO categorias (id, nombre) VALUES (1, 'Bebidas'), (2, 'Abarrotes')",
            "INSERT INTO productos (id, codigo, nombre, categoria_id, precio_venta, costo, stock, tipo_venta, unidad, "
                    + "creado_en) VALUES (1, '7501055361540', 'Refresco', 1, 2000, 1200, 47000, 'PIEZA', 'pza', "
                    + "'2026-01-01T08:00:00'), (2, 'FRIJ', 'Frijol', 2, 3500, 2500, 9750, 'PESO', 'kg', "
                    + "'2026-01-01T08:00:00')",
            "INSERT INTO clientes (id, nombre, telefono, saldo, creado_en) VALUES "
                    + "(1, 'Doña Mary', '5551234567', 3000, '2026-01-01T08:00:00')",
            "INSERT INTO turnos VALUES (1, 2, '2026-01-02T08:00:00', 50000, '2026-01-02T20:00:00', 'CERRADO')",
            "INSERT INTO turnos VALUES (2, 2, '2026-01-03T08:00:00', 50000, NULL, 'ABIERTO')",
            "INSERT INTO ventas (id, folio, turno_id, usuario_id, cliente_id, subtotal, descuento, total, estado, "
                    + "fecha) VALUES (1, 1, 1, 2, NULL, 6000, 0, 6000, 'COMPLETADA', '2026-01-02T09:00:00'), "
                    + "(2, 2, 1, 2, 1, 8750, 0, 8750, 'COMPLETADA', '2026-01-02T10:00:00')",
            "INSERT INTO ventas (id, folio, turno_id, usuario_id, subtotal, total, estado, fecha, cancelada_en, "
                    + "cancelada_por, motivo_cancelacion) VALUES (3, 3, 1, 2, 2000, 2000, 'CANCELADA', "
                    + "'2026-01-02T11:00:00', '2026-01-02T11:05:00', 1, 'Error')",
            "INSERT INTO venta_detalle VALUES (1, 1, 1, 3000, 2000, 1200, 6000), (2, 2, 2, 2500, 3500, 2500, 8750), "
                    + "(3, 3, 1, 1000, 2000, 1200, 2000)",
            "INSERT INTO venta_pagos (venta_id, metodo, monto, recibido, cambio) VALUES (1, 'EFECTIVO', 6000, 10000, "
                    + "4000), (2, 'FIADO', 5750, NULL, NULL), (2, 'TARJETA', 3000, NULL, NULL), "
                    + "(3, 'EFECTIVO', 2000, 2000, 0)",
            "INSERT INTO abonos (cliente_id, turno_id, usuario_id, monto, metodo, saldo_anterior, saldo_nuevo, fecha) "
                    + "VALUES (1, 1, 2, 2750, 'EFECTIVO', 5750, 3000, '2026-01-02T12:00:00')",
            "INSERT INTO entradas_mercancia (id, usuario_id, proveedor, total_costo, fecha) VALUES "
                    + "(1, 1, 'Coca', 60000, '2026-01-01T09:00:00')",
            "INSERT INTO entrada_detalle (entrada_id, producto_id, cantidad, costo_unitario) VALUES (1, 1, 50000, 1200)",
            "INSERT INTO movimientos_inventario (producto_id, tipo, cantidad, stock_resultante, referencia_id, "
                    + "usuario_id, motivo, fecha) VALUES (1, 'ENTRADA', 50000, 50000, 1, 1, NULL, "
                    + "'2026-01-01T09:00:00'), (1, 'VENTA', -3000, 47000, 1, 2, NULL, '2026-01-02T09:00:00'), "
                    + "(2, 'AJUSTE', 12250, 12250, NULL, 1, 'Stock inicial', '2026-01-01T09:00:00'), "
                    + "(2, 'VENTA', -2500, 9750, 2, 2, NULL, '2026-01-02T10:00:00'), "
                    + "(1, 'DEVOLUCION', 1000, 48000, 1, 2, NULL, '2026-01-02T13:00:00'), "
                    + "(1, 'SALIDA', -1000, 47000, 1, 2, 'Uso interno', '2026-01-02T14:00:00')",
            "INSERT INTO movimientos_caja (turno_id, usuario_id, tipo, monto, concepto, fecha) VALUES "
                    + "(1, 2, 'RETIRO', 10000, 'Pago a proveedor', '2026-01-02T15:00:00')",
            "INSERT INTO devoluciones (id, venta_id, turno_id, usuario_id, autorizada_por, motivo, total, fecha) "
                    + "VALUES (1, 1, 1, 2, 1, 'Caducado', 2000, '2026-01-02T13:00:00')",
            "INSERT INTO devolucion_detalle (devolucion_id, producto_id, cantidad, importe, costo_unitario) VALUES "
                    + "(1, 1, 1000, 2000, 1200)",
            "INSERT INTO salidas (id, turno_id, usuario_id, motivo, fecha) VALUES "
                    + "(1, 1, 2, 'Uso interno', '2026-01-02T14:00:00')",
            "INSERT INTO salida_detalle (salida_id, producto_id, cantidad, costo_unitario, precio_unitario) VALUES "
                    + "(1, 1, 1000, 1200, 2000)",
            "INSERT INTO cortes (turno_id, usuario_id, fecha, fondo_inicial, ventas_efectivo, ventas_tarjeta, "
                    + "ventas_transferencia, ventas_fiado, abonos_efectivo, abonos_otros, entradas_caja, retiros_caja, "
                    + "efectivo_esperado, efectivo_contado, diferencia, num_ventas, num_canceladas, ganancia_estimada) "
                    + "VALUES (1, 2, '2026-01-02T20:00:00', 50000, 6000, 3000, 0, 5750, 2750, 0, 0, 12000, 46750, "
                    + "46700, -50, 2, 1, 4100)",
            "INSERT INTO bitacora (usuario_id, accion, detalle, fecha) VALUES (1, 'LOGIN', NULL, '2026-01-02T08:00:00')");

    private static int marcarSubido(Connection c, String actualizadoEn) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE categorias SET sync_pendiente = 0 WHERE id = 1 AND actualizado_en = ?")) {
            ps.setString(1, actualizadoEn);
            return ps.executeUpdate();
        }
    }

    static String valor(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static String leer(String recurso) throws Exception {
        try (InputStream in = Migraciones.class.getResourceAsStream(recurso)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
