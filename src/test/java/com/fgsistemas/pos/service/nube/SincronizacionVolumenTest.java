package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.config.Database;
import com.fgsistemas.pos.model.Carrito;
import com.fgsistemas.pos.model.MetodoPago;
import com.fgsistemas.pos.model.Producto;
import com.fgsistemas.pos.service.AuthService;
import com.fgsistemas.pos.service.ConfiguracionInicialService;
import com.fgsistemas.pos.service.ConfiguracionInicialService.DatosIniciales;
import com.fgsistemas.pos.service.InventarioService;
import com.fgsistemas.pos.service.TurnoService;
import com.fgsistemas.pos.service.VentaService;
import com.fgsistemas.pos.service.VentaService.Pago;
import com.fgsistemas.pos.util.Sesion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Catálogo como el de una tienda real, pero más grande (la tienda 1 tiene unos 350 productos): 1,200 productos, la
 * mayoría sin categoría, la mitad con costo en $0, algunos con precio en $0, por peso, con acentos y comillas en el
 * nombre y stock en cero o negativo. Debe subir completo en lotes (500), bajar completo a otra caja con paginación
 * (1,000 por página) y vender productos sin categoría ni costo sin errores.
 */
class SincronizacionVolumenTest {

    static final String T1 = "11111111-1111-4111-8111-111111111111";
    static final String T2 = "22222222-2222-4222-8222-222222222222";
    static final int PRODUCTOS = 1_200;

    @TempDir
    Path tmp;

    private NubeEnMemoria nube;
    private NubeService servicio;

    @BeforeEach
    void preparar() {
        nube = new NubeEnMemoria();
        nube.tienda(T1, "Centro", "caja-centro@x");
        nube.tienda(T2, "Norte", "caja-norte@x");
        servicio = new NubeService(nube.fabrica());
    }

    @AfterEach
    void limpiar() {
        Sesion.cerrar();
    }

    private void caja(String nombre) throws Exception {
        Sesion.cerrar();
        Path bd = tmp.resolve(nombre).resolve("pos.db");
        boolean nueva = !bd.toFile().exists();
        Database.inicializar(bd);
        if (nueva) {
            new ConfiguracionInicialService().configurar(new DatosIniciales(
                    "Ana " + nombre, "ana", "secreta1", "secreta1", "Tienda " + nombre, null, null));
        }
        AuthService.instancia().login("ana", "secreta1");
        TurnoService turnos = new TurnoService();
        var abierto = turnos.turnoAbierto();
        if (abierto.isPresent()) {
            turnos.continuar(abierto.get());
        } else {
            turnos.abrir(50_000);
        }
    }

    private void vincular(String correo) throws Exception {
        servicio.confirmarVinculo(servicio.prepararVinculo("https://prueba.supabase.co", "sb_publishable_x", correo,
                "secreta"));
    }

    /** Como los deja "Importar de Excel": directo a la tabla, con categoría solo en 1 de cada 3. */
    private static void catalogoGrande() throws Exception {
        try (Connection c = Database.conectar()) {
            c.setAutoCommit(false);
            long categoria;
            try (Statement st = c.createStatement()) {
                st.executeUpdate("INSERT INTO categorias (nombre) VALUES ('Abarrotes')");
                try (ResultSet rs = st.executeQuery("SELECT id FROM categorias WHERE nombre = 'Abarrotes'")) {
                    rs.next();
                    categoria = rs.getLong(1);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO productos (codigo, nombre, categoria_id, "
                    + "precio_venta, costo, stock, stock_minimo, tipo_venta, unidad, activo, creado_en) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 5000, ?, ?, 1, '2026-12-05T10:00:00')")) {
                for (int i = 1; i <= PRODUCTOS; i++) {
                    boolean peso = i % 10 == 0;
                    ps.setString(1, String.valueOf(7_501_000_000_000L + i));
                    ps.setString(2, i % 7 == 0 ? "Leche \"Lala\" ñandú 1 L #" + i : "Producto " + i);
                    if (i % 3 == 0) {
                        ps.setLong(3, categoria);
                    } else {
                        ps.setObject(3, null);
                    }
                    ps.setLong(4, i % 50 == 0 ? 0 : 1_000 + i);               // algunos con precio en $0
                    ps.setLong(5, i % 2 == 0 ? 0 : 600 + i);                  // la mitad sin costo
                    ps.setLong(6, i % 25 == 0 ? -2_000 : (i % 11 == 5 ? 0 : 10_000));   // cero y negativo
                    ps.setString(7, peso ? "PESO" : "PIEZA");
                    ps.setString(8, peso ? "kg" : "pza");
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            c.commit();
        }
    }

    private static long local(String sql) throws Exception {
        try (Connection c = Database.conectar(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Producto buscar(String codigo) throws Exception {
        return new InventarioService().listar(true).stream().filter(p -> p.getCodigo().equals(codigo))
                .findFirst().orElseThrow();
    }

    @Test
    void milDoscientosProductosSinCategoriaNiCostoSubenBajanYSeVenden() throws Exception {
        caja("centro");
        catalogoGrande();
        // Dos ventas de productos sin categoría y sin costo (el 2 y el 4) y una de uno por peso (el 10).
        Carrito carrito = new Carrito();
        carrito.agregar(buscar("7501000000002"), 3_000);
        carrito.agregar(buscar("7501000000004"), 1_000);
        carrito.agregar(buscar("7501000000010"), 250);
        new VentaService().cobrar(carrito, List.of(new Pago(MetodoPago.EFECTIVO, carrito.total(), 100_000L, null)));

        vincular("caja-centro@x");
        Sincronizador.Resultado r = servicio.sincronizar().orElseThrow();
        assertEquals(0, r.pendientes(), "no queda nada por subir");
        assertEquals(PRODUCTOS, nube.filas("productos").size());
        assertEquals(PRODUCTOS, nube.filas("producto_tienda").size());
        assertEquals(PRODUCTOS, nube.filas("existencias").size());
        assertEquals(1, nube.filas("ventas").size());
        assertEquals(3, nube.filas("venta_detalle").size());

        long sinCategoria = nube.filas("productos").stream().filter(p -> p.get("categoria_id") == null).count();
        assertEquals(PRODUCTOS - PRODUCTOS / 3, sinCategoria, "sin categoría sube como vacía, no como error");
        long sinCosto = nube.filas("producto_tienda").stream()
                .filter(p -> ((Number) p.get("costo")).longValue() == 0).count();
        assertEquals(PRODUCTOS / 2, sinCosto);
        Map<String, Object> raro = nube.filas("productos").stream()
                .filter(p -> "7501000000007".equals(p.get("codigo"))).findFirst().orElseThrow();
        assertEquals("Leche \"Lala\" ñandú 1 L #7", raro.get("nombre"));
        assertTrue(nube.filas("venta_detalle").stream()
                .anyMatch(d -> ((Number) d.get("costo_unitario")).longValue() == 0), "venta con costo $0");

        // Una segunda vuelta no vuelve a subir nada.
        assertEquals(0, servicio.sincronizar().orElseThrow().subidos());

        // Otra caja baja el catálogo completo (más de una página de 1,000), sin categoría donde no la hay.
        caja("norte");
        vincular("caja-norte@x");
        servicio.sincronizar().orElseThrow();
        assertEquals(PRODUCTOS, local("SELECT count(*) FROM productos"));
        assertEquals(PRODUCTOS - PRODUCTOS / 3, local("SELECT count(*) FROM productos WHERE categoria_id IS NULL"));
        assertEquals(0, local("SELECT count(*) FROM productos WHERE activo = 1"),
                "en otra tienda llegan inactivos hasta que les pongan precio");
        Producto leche = buscar("7501000000007");
        assertEquals("Leche \"Lala\" ñandú 1 L #7", leche.getNombre());
        assertNull(leche.getCategoriaId());
    }
}
