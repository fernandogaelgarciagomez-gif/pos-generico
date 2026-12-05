package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.config.AppConfig;
import com.fgsistemas.pos.config.Database;
import com.fgsistemas.pos.service.AuthService;
import com.fgsistemas.pos.service.ConfiguracionInicialService;
import com.fgsistemas.pos.service.ConfiguracionInicialService.DatosIniciales;
import com.fgsistemas.pos.util.Sesion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El vínculo que deja el instalador (vinculo-nube.txt): se usa una vez y la contraseña nunca se queda guardada. */
class VinculoPendienteTest {

    static final String T1 = "11111111-1111-4111-8111-111111111111";

    @TempDir
    Path tmp;

    private NubeEnMemoria nube;
    private NubeService servicio;
    private Path archivo;

    @BeforeEach
    void preparar() throws Exception {
        System.setProperty(AppConfig.PROP_CARPETA_DATOS, tmp.toString());
        archivo = tmp.resolve(VinculoPendiente.ARCHIVO);
        nube = new NubeEnMemoria();
        nube.tienda(T1, "Caro", "caja-caro@x");
        servicio = new NubeService(nube.fabrica());
        Database.inicializar(tmp.resolve("pos.db"));
        new ConfiguracionInicialService().configurar(new DatosIniciales(
                "Ana", "ana", "secreta1", "secreta1", "Tienda", null, null));
        AuthService.instancia().login("ana", "secreta1");
    }

    @AfterEach
    void limpiar() {
        Sesion.cerrar();
        System.clearProperty(AppConfig.PROP_CARPETA_DATOS);
    }

    /** Como lo escribe instalar.ps1: UTF-8 sin BOM, diagonal invertida doble. */
    private void escribir(String contrasena) throws Exception {
        String texto = "url=https://prueba.supabase.co\nllave=sb_publishable_x\ncorreo=caja-caro@x\n"
                + (contrasena == null ? "" : "contrasena=" + contrasena.replace("\\", "\\\\") + "\n");
        Files.writeString(archivo, texto, StandardCharsets.UTF_8);
    }

    private String contenido() throws Exception {
        return Files.readString(archivo, StandardCharsets.UTF_8);
    }

    @Test
    void sinArchivoNoHaceNada() throws Exception {
        assertTrue(servicio.prepararVinculoPendiente().isEmpty());
        assertFalse(servicio.vinculada());
    }

    @Test
    void conContrasenaVinculaYBorraElArchivo() throws Exception {
        escribir("secreta");
        NubeService.Pendiente p = servicio.prepararVinculoPendiente().orElseThrow();
        assertFalse(p.faltaContrasena());
        assertEquals("Caro", p.propuesta().tiendaNombre());
        assertFalse(contenido().contains("contrasena"), "la contraseña se borra en cuanto se usa");
        assertTrue(contenido().contains("correo=caja-caro@x"), "lo demás se queda para Configuración");

        servicio.confirmarVinculo(p.propuesta());
        assertTrue(servicio.vinculada());
        assertEquals(T1, servicio.tienda().uuid());
        assertFalse(Files.exists(archivo), "ya vinculada, el archivo sobra");
    }

    @Test
    void sinContrasenaSoloAvisaYDejaLosDatos() throws Exception {
        escribir(null);
        NubeService.Pendiente p = servicio.prepararVinculoPendiente().orElseThrow();
        assertTrue(p.faltaContrasena());
        assertEquals("https://prueba.supabase.co", p.datos().url());
        assertEquals("caja-caro@x", p.datos().correo());
        assertTrue(Files.exists(archivo));
        assertFalse(servicio.vinculada());
    }

    @Test
    void contrasenaIncorrectaSeBorraIgual() throws Exception {
        escribir("otra\\cosa");
        assertThrows(NubeException.class, () -> servicio.prepararVinculoPendiente());
        assertFalse(contenido().contains("contrasena"));
        assertFalse(servicio.vinculada());
        assertTrue(VinculoPendiente.leer().orElseThrow().correo().equals("caja-caro@x"));
    }

    @Test
    void siYaEstaVinculadaSoloBorraElArchivo() throws Exception {
        escribir("secreta");
        servicio.confirmarVinculo(servicio.prepararVinculoPendiente().orElseThrow().propuesta());
        escribir("secreta");
        assertTrue(servicio.prepararVinculoPendiente().isEmpty());
        assertFalse(Files.exists(archivo));
    }

    @Test
    void diagonalInvertidaEnLaContrasenaLlegaIgual() throws Exception {
        escribir("a\\b");
        assertEquals("a\\b", VinculoPendiente.leer().orElseThrow().contrasena());
    }
}
