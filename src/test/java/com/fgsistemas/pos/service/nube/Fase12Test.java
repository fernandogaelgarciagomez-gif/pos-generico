package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.config.Database;
import com.fgsistemas.pos.model.Carrito;
import com.fgsistemas.pos.model.Cliente;
import com.fgsistemas.pos.model.MetodoPago;
import com.fgsistemas.pos.model.Producto;
import com.fgsistemas.pos.model.TipoVenta;
import com.fgsistemas.pos.service.AuthService;
import com.fgsistemas.pos.service.ClienteService;
import com.fgsistemas.pos.service.ConfiguracionInicialService;
import com.fgsistemas.pos.service.ConfiguracionInicialService.DatosIniciales;
import com.fgsistemas.pos.service.CorteService;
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
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fase 12, criterio de aceptación: dos cajas (tienda 1 y tienda 2, cada una con su pos.db) contra la nube.
 * Ventas y cortes de ambas llegan; un precio de la web llega solo a su tienda; sin internet se sigue vendiendo y al
 * volver sube todo sin duplicar.
 */
class Fase12Test {

    static final String T1 = "11111111-1111-4111-8111-111111111111";
    static final String T2 = "22222222-2222-4222-8222-222222222222";

    @TempDir
    Path tmp;

    private NubeEnMemoria nube;
    private NubeService servicio;

    @BeforeEach
    void preparar() throws Exception {
        nube = new NubeEnMemoria();
        nube.tienda(T1, "Centro", "caja-centro@x");
        nube.tienda(T2, "Norte", "caja-norte@x");
        servicio = new NubeService(nube.fabrica());
    }

    @AfterEach
    void limpiar() {
        Sesion.cerrar();
    }

    // ------------------------------------------------------------------ ayudas

    /** Abre (o crea) la caja indicada y entra como su admin. */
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
        NubeService.Propuesta p = servicio.prepararVinculo("https://prueba.supabase.co", "sb_publishable_x", correo,
                "secreta");
        servicio.confirmarVinculo(p);
    }

    private static Producto producto(String codigo, String nombre, long precio, long costo, long stock) {
        Producto p = new Producto();
        p.setCodigo(codigo);
        p.setNombre(nombre);
        p.setTipoVenta(TipoVenta.PIEZA);
        p.setUnidad("pza");
        p.setPrecioVenta(precio);
        p.setCosto(costo);
        p.setStock(stock);
        p.setStockMinimo(1_000);
        return p;
    }

    private static Producto buscar(String codigo) throws Exception {
        return new InventarioService().listar(true).stream().filter(p -> p.getCodigo().equals(codigo))
                .findFirst().orElseThrow();
    }

    private static VentaService.VentaRegistrada vender(String codigo, long piezas, Cliente fiado) throws Exception {
        Carrito c = new Carrito();
        Producto p = buscar(codigo);
        c.agregar(p, piezas * 1000);
        if (fiado != null) {
            c.setCliente(fiado);
            return new VentaService().cobrar(c, List.of(new Pago(MetodoPago.FIADO, c.total(), null, null)));
        }
        return new VentaService().cobrar(c, List.of(new Pago(MetodoPago.EFECTIVO, c.total(), c.total() + 500, null)));
    }

    private Sincronizador.Resultado sincronizar() throws Exception {
        return servicio.sincronizar().orElseThrow();
    }

    private static String local(String sql) throws Exception {
        try (Connection c = Database.conectar(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private Map<String, Object> enNube(String tabla, String campo, Object valor) {
        return nube.filas(tabla).stream().filter(f -> valor.equals(f.get(campo))).findFirst().orElse(null);
    }

    private void precioDesdeLaWeb(String productoUuid, String tienda, long precio, boolean activo) throws Exception {
        Thread.sleep(5);
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("producto_id", productoUuid);
        f.put("tienda_id", tienda);
        f.put("precio_venta", precio);
        f.put("costo", 900L);
        f.put("stock_minimo", 1000L);
        f.put("activo", activo);
        f.put("actualizado_en", Instant.now().toString());
        nube.comoDueno("producto_tienda", f, "producto_id,tienda_id");
        Thread.sleep(5);
    }

    // ------------------------------------------------------------------ pruebas

    @Test
    void cajaConHistorialSeVinculaYSubeTodoUnaSolaVez() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), "Bebidas");
        Cliente mary = new ClienteService().crear("Doña Mary", "5551234567", "vive enfrente");
        vender("7501", 3, null);
        vender("7501", 2, mary);
        new ClienteService().abonar(mary.getId(), 1500, MetodoPago.EFECTIVO, null);
        new CorteService().cerrarTurno(Sesion.turno().getId(), 50_000 + 6_000 + 1_500, null, null);
        assertTrue(Sincronizador.pendientes() > 0);

        vincular("caja-centro@x");
        assertEquals(T1, local("SELECT uuid FROM tienda"));
        assertEquals("Centro", local("SELECT nombre FROM tienda"));
        Sincronizador.Resultado r = sincronizar();

        assertEquals(0, r.pendientes(), "todo subido");
        assertEquals(0, Sincronizador.pendientes());
        assertEquals(2, nube.filas("ventas").size());
        assertEquals(2, nube.filas("venta_detalle").size());
        assertEquals(1, nube.filas("cortes").size());
        assertEquals(1, nube.filas("abonos").size());
        assertTrue(nube.filas("movimientos_inventario").size() >= 3, "alta + dos ventas en el kardex");
        nube.filas("ventas").forEach(v -> assertEquals(T1, v.get("tienda_id")));

        Map<String, Object> cliente = nube.filas("clientes").get(0);
        assertEquals("Doña Mary", cliente.get("nombre"));
        assertFalse(cliente.containsKey("telefono"), "solo el nombre sube (decisión 94)");
        assertFalse(cliente.containsKey("notas"));
        assertEquals(2500L, cliente.get("saldo"), "4000 fiado - 1500 abonado");

        Map<String, Object> pago = enNube("venta_pagos", "metodo", "EFECTIVO");
        assertEquals(6500L, pago.get("recibido"));
        assertEquals(500L, pago.get("cambio_entregado"));
        Map<String, Object> venta = nube.filas("ventas").get(0);
        assertTrue(venta.get("fecha").toString().matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d(:\\d\\d)?[+-]\\d\\d:\\d\\d"),
                "fecha con zona horaria: " + venta.get("fecha"));
        assertEquals("Ana centro", venta.get("cajero"), "el cajero sube como nombre (decisión 100)");

        String uuidRefresco = local("SELECT uuid FROM productos WHERE codigo = '7501'");
        assertEquals("Refresco", enNube("productos", "id", uuidRefresco).get("nombre"));
        assertEquals(45_000L, enNube("existencias", "producto_id", uuidRefresco).get("stock"));
        assertEquals(2000L, enNube("producto_tienda", "producto_id", uuidRefresco).get("precio_venta"));
        assertEquals("Bebidas", nube.filas("categorias").get(0).get("nombre"));
        assertEquals(nube.filas("categorias").get(0).get("id"), enNube("productos", "id", uuidRefresco)
                .get("categoria_id"));

        Map<String, Object> latido = enNube("latidos", "tienda_id", T1);
        assertEquals(0L, ((Number) latido.get("pendientes")).longValue(), "la caja avisa que terminó al día");
        assertNotNull(latido.get("zona_horaria"), "y su zona horaria, para el 'hoy' de la web");
        assertNotNull(latido.get("version_caja"));

        long cambioAntes = nube.cambio;
        Sincronizador.Resultado otra = sincronizar();
        assertEquals(0, otra.subidos(), "la segunda vuelta no sube nada");
        assertEquals(cambioAntes, nube.cambio, "ni cambia nada en la nube");
    }

    @Test
    void laTiendaDosRecibeElCatalogoSinPrecioEInactivoHastaQueElDuenoLePonePrecio() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), "Bebidas");
        vincular("caja-centro@x");
        sincronizar();
        String uuid = local("SELECT uuid FROM productos WHERE codigo = '7501'");

        caja("norte");
        vincular("caja-norte@x");
        Sincronizador.Resultado r = sincronizar();
        assertTrue(r.bajados() >= 2, "baja categoría y producto");
        Producto p = buscar("7501");
        assertEquals(uuid, local("SELECT uuid FROM productos WHERE codigo = '7501'"), "mismo producto, mismo uuid");
        assertEquals("Bebidas", local("SELECT c.nombre FROM productos p JOIN categorias c ON c.id = p.categoria_id"));
        assertFalse(p.isActivo(), "sin precio de esta tienda no se puede vender en $0");
        assertEquals(0, p.getPrecioVenta());
        assertEquals(0, p.getStock());
        assertEquals(0, Sincronizador.pendientes(), "lo que bajó no se vuelve a subir");

        precioDesdeLaWeb(uuid, T2, 2300, true);
        sincronizar();
        p = buscar("7501");
        assertTrue(p.isActivo());
        assertEquals(2300, p.getPrecioVenta());

        caja("centro");
        sincronizar();
        assertEquals(2000, buscar("7501").getPrecioVenta(), "el precio de Norte no cambia el de Centro");
    }

    @Test
    void unaVentaEnLaCajaNoPisaElPrecioQuePusoElDuenoEnLaWeb() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), null);
        vincular("caja-centro@x");
        sincronizar();
        String uuid = local("SELECT uuid FROM productos WHERE codigo = '7501'");

        precioDesdeLaWeb(uuid, T1, 2500, true);   // el dueño sube el precio…
        vender("7501", 1, null);                 // …y la caja vende antes de enterarse (cambia el stock)
        sincronizar();

        assertEquals(2500, buscar("7501").getPrecioVenta(), "la caja toma el precio nuevo");
        assertEquals(2500L, enNube("producto_tienda", "producto_id", uuid).get("precio_venta"),
                "la nube conserva el precio del dueño");
        assertEquals(49_000L, enNube("existencias", "producto_id", uuid).get("stock"), "y el stock nuevo de la caja");
    }

    @Test
    void sinInternetSeSigueVendiendoYAlVolverSubeSinDuplicar() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), null);
        vincular("caja-centro@x");
        sincronizar();

        nube.sinInternet = true;
        vender("7501", 1, null);
        vender("7501", 2, null);
        NubeException e = assertThrows(NubeException.class, () -> servicio.sincronizar());
        assertTrue(e.sinConexion());
        assertNotNull(servicio.conexion().orElseThrow().ultimoError(), "el error queda para mostrarlo");
        assertTrue(Sincronizador.pendientes() > 0);

        nube.sinInternet = false;
        sincronizar();
        sincronizar();
        assertEquals(2, nube.filas("ventas").size(), "dos ventas, sin duplicados");
        assertEquals(0, Sincronizador.pendientes());
        assertEquals(null, servicio.conexion().orElseThrow().ultimoError(), "se borra el error al sincronizar");
        assertNotNull(servicio.conexion().orElseThrow().ultimaSyncEn());
    }

    @Test
    void unaCancelacionLlegaALaNube() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), null);
        vincular("caja-centro@x");
        long ventaId = vender("7501", 1, null).id();
        sincronizar();
        Thread.sleep(5);
        new VentaService().cancelar(ventaId, "Se equivocó", null);
        sincronizar();
        assertEquals("CANCELADA", nube.filas("ventas").get(0).get("estado"));
        assertEquals(50_000L, nube.filas("existencias").get(0).get("stock"), "el stock regresó");
    }

    @Test
    void productoDadoDeAltaEnLasDosCajasAntesDeVincularSeEmparejaPorCodigo() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), "Bebidas");
        vincular("caja-centro@x");
        sincronizar();

        caja("norte");
        new InventarioService().crear(producto("7501", "Refresco 600", 2200, 1300, 10_000), "Bebidas");
        vincular("caja-norte@x");
        sincronizar();

        assertEquals(1, nube.filas("productos").size(), "un solo producto en el catálogo común");
        assertEquals(1, nube.filas("categorias").size());
        String uuid = nube.filas("productos").get(0).get("id").toString();
        assertEquals(uuid, local("SELECT uuid FROM productos WHERE codigo = '7501'"), "Norte adoptó el uuid");
        Map<String, Object> precioNorte = nube.filas("producto_tienda").stream()
                .filter(f -> T2.equals(f.get("tienda_id"))).findFirst().orElseThrow();
        assertEquals(2200L, precioNorte.get("precio_venta"), "Norte conserva su propio precio");
        assertEquals(10_000L, nube.filas("existencias").stream().filter(f -> T2.equals(f.get("tienda_id")))
                .findFirst().orElseThrow().get("stock"));
        assertEquals(2, nube.filas("producto_tienda").size());
    }

    @Test
    void noSeVinculaUnaCajaNuevaATiendaQueYaTieneVentasDeOtraCaja() throws Exception {
        caja("centro");
        new InventarioService().crear(producto("7501", "Refresco", 2000, 1200, 50_000), null);
        vender("7501", 1, null);
        vincular("caja-centro@x");
        sincronizar();

        caja("reinstalada");
        NubeService.Propuesta p = servicio.prepararVinculo("https://prueba.supabase.co", "sb_publishable_x",
                "caja-centro@x", "secreta");
        assertTrue(p.bloqueada());
        assertThrows(IllegalStateException.class, () -> servicio.confirmarVinculo(p));

        caja("centro");   // la misma caja sí puede volver a vincularse (p. ej. si venció la sesión)
        NubeService.Propuesta otraVez = servicio.prepararVinculo("https://prueba.supabase.co", "sb_publishable_x",
                "caja-centro@x", "secreta");
        assertFalse(otraVez.bloqueada());
    }

    @Test
    void validacionesAlVincular() throws Exception {
        caja("centro");
        assertThrows(IllegalArgumentException.class, () -> servicio.prepararVinculo("http://x.supabase.co",
                "sb_publishable_x", "caja-centro@x", "secreta"), "solo https");
        assertThrows(IllegalArgumentException.class, () -> servicio.prepararVinculo("https://x.supabase.co",
                "sb_secret_abc", "caja-centro@x", "secreta"), "nunca la llave secret");
        NubeException e = assertThrows(NubeException.class, () -> servicio.prepararVinculo("https://x.supabase.co",
                "sb_publishable_x", "caja-centro@x", "mala"));
        assertEquals("Correo o contraseña incorrectos.", e.getMessage());
        assertFalse(servicio.vinculada());
        assertTrue(servicio.sincronizar().isEmpty(), "sin vincular no hace nada");
    }

    @Test
    void desvincularDejaDeSincronizar() throws Exception {
        caja("centro");
        vincular("caja-centro@x");
        assertTrue(servicio.vinculada());
        servicio.desvincular();
        assertFalse(servicio.vinculada());
        assertEquals("0", local("SELECT vinculada FROM tienda"));
        int antes = nube.peticiones;
        assertTrue(servicio.sincronizar().isEmpty());
        assertEquals(antes, nube.peticiones);
    }
}
