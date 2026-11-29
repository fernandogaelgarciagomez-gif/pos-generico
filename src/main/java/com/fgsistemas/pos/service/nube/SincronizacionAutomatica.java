package com.fgsistemas.pos.service.nube;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Sincroniza sola cada 5 minutos, al hacer el corte y cuando se pide desde Configuración → Nube.
 * Corre en un hilo aparte (nunca en el de la pantalla) y avisa el estado a quien escuche (barra superior).
 */
public final class SincronizacionAutomatica {

    private static final Logger LOG = Logger.getLogger(SincronizacionAutomatica.class.getName());
    static final long CADA_MINUTOS = 5;
    static final long REFRESCO_SEGUNDOS = 30;

    /** Estado para mostrar. {@code pendientes} = renglones sin subir. */
    public record Estado(boolean vinculada, boolean sincronizando, String ultimaSyncEn, String error, long pendientes) {
    }

    private static final SincronizacionAutomatica INSTANCIA = new SincronizacionAutomatica();

    private final NubeService servicio = new NubeService();
    private final List<Consumer<Estado>> escuchas = new CopyOnWriteArrayList<>();
    private ScheduledExecutorService hilo;
    private volatile Estado estado = new Estado(false, false, null, null, 0);

    private SincronizacionAutomatica() {
    }

    public static SincronizacionAutomatica get() {
        return INSTANCIA;
    }

    /** Arranca el reloj (una vez, al abrir el programa). Si la caja no está vinculada, cada vuelta no hace nada. */
    public synchronized void iniciar() {
        if (hilo != null) {
            return;
        }
        hilo = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sincronizar-nube");
            t.setDaemon(true);
            return t;
        });
        hilo.scheduleWithFixedDelay(this::vuelta, 20, CADA_MINUTOS * 60, TimeUnit.SECONDS);
        // Entre vueltas, recontar lo pendiente (consulta local) para que la barra no diga "al día" con ventas sin
        // subir. Mismo hilo: nunca se cruza con una vuelta.
        hilo.scheduleWithFixedDelay(() -> refrescarEstado(false), REFRESCO_SEGUNDOS, REFRESCO_SEGUNDOS,
                TimeUnit.SECONDS);
        refrescarEstado(false);
    }

    /** Pide una vuelta ya (al corte, botón "Sincronizar ahora"). */
    public void pedirAhora() {
        ScheduledExecutorService h = hilo;
        if (h != null) {
            h.execute(this::vuelta);
        }
    }

    public synchronized void detener() {
        if (hilo != null) {
            hilo.shutdownNow();
            hilo = null;
        }
    }

    public Estado estado() {
        return estado;
    }

    /** Escucha cambios de estado (se llama desde el hilo de sincronización; usar Platform.runLater en pantallas). */
    public Runnable escuchar(Consumer<Estado> escucha) {
        escuchas.add(escucha);
        escucha.accept(estado);
        return () -> escuchas.remove(escucha);
    }

    /** Vuelve a leer el estado de la BD y avisa (p. ej. después de vincular o desvincular). */
    public void refrescarEstado(boolean sincronizando) {
        try {
            Optional<NubeService.Conexion> c = servicio.conexion();
            publicar(new Estado(c.isPresent(), sincronizando, c.map(NubeService.Conexion::ultimaSyncEn).orElse(null),
                    c.map(NubeService.Conexion::ultimoError).orElse(null), Sincronizador.pendientes()));
        } catch (SQLException e) {
            LOG.log(Level.FINE, "No se pudo leer el estado de la nube", e);
        }
    }

    private void vuelta() {
        try {
            if (!servicio.vinculada()) {
                refrescarEstado(false);
                return;
            }
            refrescarEstado(true);
            servicio.sincronizar();
        } catch (Exception e) {
            // ya quedó en la tabla nube y en el log (NubeService)
        } finally {
            refrescarEstado(false);
        }
    }

    private void publicar(Estado nuevo) {
        estado = nuevo;
        for (Consumer<Estado> e : escuchas) {
            try {
                e.accept(nuevo);
            } catch (RuntimeException ex) {
                LOG.log(Level.FINE, "Escucha de estado de la nube falló", ex);
            }
        }
    }
}
