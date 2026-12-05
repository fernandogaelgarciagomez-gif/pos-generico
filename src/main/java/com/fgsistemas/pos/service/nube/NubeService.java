package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.config.Database;
import com.fgsistemas.pos.dao.BitacoraDao;
import com.fgsistemas.pos.dao.TiendaDao;
import com.fgsistemas.pos.model.Permiso;
import com.fgsistemas.pos.model.Tienda;
import com.fgsistemas.pos.util.Fechas;
import com.fgsistemas.pos.util.Sesion;

import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Vincular esta caja con la nube, desvincularla, sincronizar y consultar el estado (Configuración → Nube).
 * Vincular/desvincular son de administrador ({@link Permiso#CONFIGURACION}); sincronizar no pide sesión porque
 * también corre sola en segundo plano.
 */
public class NubeService {

    private static final Logger LOG = Logger.getLogger(NubeService.class.getName());

    /** Datos guardados de la conexión. */
    public record Conexion(String url, String llave, String correo, String usuarioId, String refreshToken,
                           String vinculadaEn, String ultimaSyncEn, String ultimoError, String ultimoErrorEn) {
    }

    /** Lo que se encontró al entrar con la cuenta de la caja, antes de confirmar el vínculo. */
    public record Propuesta(String url, String llave, String correo, Nube.Sesion sesion, String tiendaId,
                            String tiendaNombre, boolean nubeTieneVentas, boolean esLaMismaTienda) {
        /** Otra caja ya subió ventas de esa tienda: vincular aquí mezclaría dos historiales. */
        public boolean bloqueada() {
            return nubeTieneVentas && !esLaMismaTienda;
        }
    }

    /** Fabrica la nube a partir de url, llave, refresh token y quién guarda el refresh token nuevo. */
    public interface Fabrica {
        Nube crear(String url, String llave, String refreshToken, java.util.function.Consumer<String> alRenovar);
    }

    private final Fabrica fabrica;
    private final TiendaDao tiendaDao = new TiendaDao();
    private final BitacoraDao bitacoraDao = new BitacoraDao();

    public NubeService() {
        this(SupabaseNube::new);
    }

    public NubeService(Fabrica fabrica) {
        this.fabrica = fabrica;
    }

    // ------------------------------------------------------------------ estado

    public Optional<Conexion> conexion() throws SQLException {
        try (Connection c = Database.conectar(); PreparedStatement ps = c.prepareStatement(
                "SELECT url, llave, correo, usuario_id, refresh_token, vinculada_en, ultima_sync_en, ultimo_error, "
                        + "ultimo_error_en FROM nube WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(new Conexion(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9)));
        }
    }

    public boolean vinculada() throws SQLException {
        return conexion().isPresent();
    }

    public Tienda tienda() throws SQLException {
        try (Connection c = Database.conectar()) {
            return tiendaDao.obtener(c);
        }
    }

    // ------------------------------------------------------------------ vincular

    /** Entra con la cuenta de la caja y averigua a qué tienda pertenece. No guarda nada todavía. */
    public Propuesta prepararVinculo(String url, String llave, String correo, String contrasena)
            throws NubeException, SQLException {
        Sesion.requiere(Permiso.CONFIGURACION);
        String u = url == null ? "" : url.trim();
        if (!u.startsWith("https://") || URI.create(u).getHost() == null) {
            throw new IllegalArgumentException("La dirección debe empezar con https:// (por ejemplo "
                    + "https://xxxx.supabase.co).");
        }
        if (llave == null || llave.isBlank() || llave.trim().startsWith("sb_secret")) {
            throw new IllegalArgumentException("Escribe la llave publishable (empieza con sb_publishable_). "
                    + "Nunca uses la llave secret en la caja.");
        }
        if (correo == null || correo.isBlank() || contrasena == null || contrasena.isEmpty()) {
            throw new IllegalArgumentException("Escribe el correo y la contraseña de la cuenta de esta caja.");
        }
        Nube nube = fabrica.crear(u, llave.trim(), null, t -> { });
        Nube.Sesion sesion = nube.iniciarSesion(correo.trim(), contrasena);
        List<Map<String, Object>> perfil = nube.consultar("perfiles",
                "select=rol,tienda_id&usuario_id=eq." + sesion.usuarioId());
        if (perfil.isEmpty()) {
            throw new IllegalArgumentException("Esta cuenta no tiene papel asignado en la nube (falta su renglón en "
                    + "perfiles; ver nube/CUENTAS.md).");
        }
        if (!"TIENDA".equals(perfil.get(0).get("rol"))) {
            throw new IllegalArgumentException("Esa es la cuenta del dueño (para la web). En la caja usa la cuenta "
                    + "de la caja de esta tienda.");
        }
        String tiendaId = perfil.get(0).get("tienda_id").toString();
        List<Map<String, Object>> t = nube.consultar("tiendas", "select=id,nombre&id=eq." + tiendaId);
        String nombre = t.isEmpty() ? "?" : String.valueOf(t.get(0).get("nombre"));
        boolean conVentas = !nube.consultar("ventas", "select=id&tienda_id=eq." + tiendaId + "&limit=1").isEmpty();
        boolean misma = tiendaId.equals(tienda().uuid());
        return new Propuesta(u, llave.trim(), correo.trim(), sesion, tiendaId, nombre, conVentas, misma);
    }

    /** Guarda el vínculo: esta caja pasa a ser la tienda de la propuesta y bajará todo el catálogo. */
    public void confirmarVinculo(Propuesta p) throws SQLException {
        Sesion.requiere(Permiso.CONFIGURACION);
        if (p.bloqueada()) {
            throw new IllegalStateException("La tienda \"" + p.tiendaNombre() + "\" ya tiene ventas en la nube "
                    + "subidas desde otra caja. No se puede vincular esta caja a la misma tienda (se mezclarían dos "
                    + "historiales). Usa la cuenta de otra tienda o pide ayuda.");
        }
        Long usuario = Sesion.haySesion() ? Sesion.usuario().getId() : null;
        Database.enTransaccion(c -> {
            ejecutar(c, "UPDATE tienda SET uuid = ?, nombre = ?, vinculada = 1 WHERE id = 1", p.tiendaId(),
                    p.tiendaNombre());
            ejecutar(c, "DELETE FROM nube");
            ejecutar(c, "INSERT INTO nube (id, url, llave, correo, usuario_id, refresh_token, vinculada_en) "
                            + "VALUES (1, ?, ?, ?, ?, ?, ?)", p.url(), p.llave(), p.correo(), p.sesion().usuarioId(),
                    p.sesion().refreshToken(), Fechas.ahoraTexto());
            ejecutar(c, "DELETE FROM sync_estado WHERE clave LIKE 'bajada.%'");
            bitacoraDao.registrar(c, usuario, "NUBE_VINCULADA", "Tienda " + p.tiendaNombre() + " · " + p.correo());
            return null;
        });
        VinculoPendiente.borrar();
    }

    /** Lo que se hizo con los datos que dejó el instalador ({@link VinculoPendiente}). */
    public record Pendiente(VinculoPendiente.Datos datos, Propuesta propuesta) {
        /** Hay datos pero sin contraseña: se escribe en Configuración → Nube (con lo demás ya lleno). */
        public boolean faltaContrasena() {
            return propuesta == null;
        }
    }

    /**
     * Si el instalador dejó datos para vincular y la caja no está vinculada, entra a la nube con ellos y devuelve la
     * propuesta (falta confirmarla con {@link #confirmarVinculo}). La contraseña se borra del archivo en cuanto se
     * usa, salga bien o mal. Si la caja ya está vinculada, el archivo sobra y se borra.
     */
    public Optional<Pendiente> prepararVinculoPendiente() throws NubeException, SQLException {
        Optional<VinculoPendiente.Datos> datos = VinculoPendiente.leer();
        if (datos.isEmpty()) {
            return Optional.empty();
        }
        if (vinculada()) {
            VinculoPendiente.borrar();
            return Optional.empty();
        }
        VinculoPendiente.Datos d = datos.get();
        if (!d.tieneContrasena()) {
            return Optional.of(new Pendiente(d, null));
        }
        try {
            return Optional.of(new Pendiente(d, prepararVinculo(d.url(), d.llave(), d.correo(), d.contrasena())));
        } finally {
            VinculoPendiente.olvidarContrasena();
        }
    }

    /** Pregunta antes de vincular (la misma desde Configuración y desde el vínculo que dejó el instalador). */
    public static String textoConfirmacion(Propuesta p) {
        return "Esta caja quedará como la tienda \"" + p.tiendaNombre() + "\".\n\n"
                + "Se subirá todo su historial (ventas, cortes, inventario, fiados) y se bajarán los productos "
                + "de las otras tiendas (llegan sin precio e inactivos hasta que se les ponga precio aquí o en la "
                + "web).\n\n¿Vincular?";
    }

    public static String textoBloqueada(Propuesta p) {
        return "La tienda \"" + p.tiendaNombre() + "\" ya tiene ventas en la nube subidas desde otra caja. No se "
                + "puede vincular esta caja a la misma tienda: se mezclarían dos historiales. Revisa que sea la "
                + "cuenta de la caja de ESTA tienda.";
    }

    public void desvincular() throws SQLException {
        Sesion.requiere(Permiso.CONFIGURACION);
        Long usuario = Sesion.haySesion() ? Sesion.usuario().getId() : null;
        Database.enTransaccion(c -> {
            ejecutar(c, "DELETE FROM nube");
            ejecutar(c, "UPDATE tienda SET vinculada = 0 WHERE id = 1");
            bitacoraDao.registrar(c, usuario, "NUBE_DESVINCULADA", null);
            return null;
        });
    }

    // ------------------------------------------------------------------ sincronizar

    /**
     * Una vuelta completa. Devuelve vacío si la caja no está vinculada. Guarda la hora o el error en la tabla nube.
     */
    public synchronized Optional<Sincronizador.Resultado> sincronizar() throws NubeException, SQLException {
        Optional<Conexion> con = conexion();
        if (con.isEmpty()) {
            return Optional.empty();
        }
        Conexion k = con.get();
        Nube nube = fabrica.crear(k.url(), k.llave(), k.refreshToken(), this::guardarRefreshToken);
        try {
            Sincronizador.Resultado r = new Sincronizador(nube).sincronizar();
            try (Connection c = Database.conectar()) {
                ejecutar(c, "UPDATE nube SET ultima_sync_en = ?, ultimo_error = NULL, ultimo_error_en = NULL "
                        + "WHERE id = 1", Fechas.ahoraTexto());
            }
            return Optional.of(r);
        } catch (NubeException | SQLException | RuntimeException e) {
            LOG.log(e instanceof NubeException n && n.sinConexion() ? Level.INFO : Level.WARNING,
                    "Sincronización con la nube fallida", e);
            try (Connection c = Database.conectar()) {
                ejecutar(c, "UPDATE nube SET ultimo_error = ?, ultimo_error_en = ? WHERE id = 1",
                        mensaje(e), Fechas.ahoraTexto());
            } catch (SQLException ignorado) {
                // si ni eso se puede, ya quedó en el log
            }
            throw e;
        }
    }

    private void guardarRefreshToken(String token) {
        try (Connection c = Database.conectar()) {
            ejecutar(c, "UPDATE nube SET refresh_token = ? WHERE id = 1", token);
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "No se pudo guardar la sesión de la nube", e);
        }
    }

    /** Mensaje para mostrar de cualquier error de sincronización. */
    public static String mensaje(Throwable e) {
        if (e instanceof NubeException) {
            return e.getMessage();
        }
        if (e instanceof SQLException) {
            return "Error en la base de datos local: " + e.getMessage();
        }
        return "Error inesperado: " + e;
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
