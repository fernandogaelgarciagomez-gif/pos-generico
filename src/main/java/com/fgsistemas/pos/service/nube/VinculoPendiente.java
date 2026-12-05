package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.config.AppConfig;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

/**
 * Datos para vincular la caja que dejó el instalador (archivo {@code vinculo-nube.txt} en la carpeta de datos).
 * Al entrar el administrador, la caja se vincula sola con ellos; después el archivo se borra.
 * <p>
 * DECISION: el archivo viaja solo en la USB de la tienda, nunca en el zip público ni en git. La contraseña de la
 * cuenta de la caja no va en la USB: la pide el instalador (o se escribe en Configuración → Nube) y se borra del
 * archivo en cuanto se usa, salga bien o mal (decisión 113).
 */
public final class VinculoPendiente {

    public static final String ARCHIVO = "vinculo-nube.txt";

    /** {@code contrasena} puede venir vacía: entonces se pide en Configuración → Nube. */
    public record Datos(String url, String llave, String correo, String contrasena) {
        public boolean tieneContrasena() {
            return contrasena != null && !contrasena.isEmpty();
        }
    }

    private VinculoPendiente() {
    }

    static Path ruta() {
        return AppConfig.carpetaDatos().resolve(ARCHIVO);
    }

    /** Vacío si no hay archivo o no trae al menos la dirección. */
    public static Optional<Datos> leer() {
        Path p = ruta();
        if (!Files.isRegularFile(p)) {
            return Optional.empty();
        }
        Properties props = new Properties();
        try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
            props.load(r);
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
        String url = limpio(props.getProperty("url"));
        if (url.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Datos(url, limpio(props.getProperty("llave")), limpio(props.getProperty("correo")),
                props.getProperty("contrasena", "").strip()));
    }

    /** Quita la contraseña del archivo (deja dirección, llave y correo para llenar Configuración → Nube). */
    public static void olvidarContrasena() {
        leer().filter(Datos::tieneContrasena).ifPresent(d -> {
            Properties props = new Properties();
            props.setProperty("url", d.url());
            props.setProperty("llave", d.llave());
            props.setProperty("correo", d.correo());
            try (Writer w = Files.newBufferedWriter(ruta(), StandardCharsets.UTF_8)) {
                props.store(w, "Vincular con la nube (falta la contraseña: Configuracion > Nube)");
            } catch (IOException e) {
                borrar();
            }
        });
    }

    public static void borrar() {
        try {
            Files.deleteIfExists(ruta());
        } catch (IOException ignorado) {
            // si no se puede borrar, al siguiente login se vuelve a intentar y se borra al ver que ya está vinculada
        }
    }

    private static String limpio(String s) {
        return s == null ? "" : s.strip();
    }
}
