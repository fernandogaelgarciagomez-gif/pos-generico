package com.fgsistemas.pos.service.nube;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El cliente HTTP contra un servidor local que imita las respuestas de Supabase. */
class SupabaseNubeTest {

    private HttpServer servidor;
    private String url;
    private final List<String> vistas = new ArrayList<>();
    private final List<String> tokensGuardados = new ArrayList<>();
    private final AtomicInteger renovaciones = new AtomicInteger();
    private volatile boolean tokenVencido;

    @BeforeEach
    void arrancar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/", this::atender);
        servidor.start();
        url = "http://127.0.0.1:" + servidor.getAddress().getPort() + "/";
    }

    @AfterEach
    void parar() {
        servidor.stop(0);
    }

    private void atender(HttpExchange x) throws IOException {
        String cuerpo = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String ruta = x.getRequestURI().toString();
        vistas.add(x.getRequestMethod() + " " + ruta + " apikey=" + x.getRequestHeaders().getFirst("apikey")
                + " auth=" + x.getRequestHeaders().getFirst("Authorization")
                + " prefer=" + x.getRequestHeaders().getFirst("Prefer") + " body=" + cuerpo);
        if (ruta.startsWith("/auth/v1/token?grant_type=password")) {
            if (cuerpo.contains("\"password\":\"mala\"")) {
                responder(x, 400, "{\"code\":400,\"error_code\":\"invalid_credentials\",\"msg\":\"Invalid login credentials\"}");
            } else {
                responder(x, 200, "{\"access_token\":\"A1\",\"refresh_token\":\"R1\",\"user\":{\"id\":\"u-1\"}}");
            }
        } else if (ruta.startsWith("/auth/v1/token?grant_type=refresh_token")) {
            renovaciones.incrementAndGet();
            if (cuerpo.contains("REVOCADO")) {
                responder(x, 400, "{\"code\":400,\"error_code\":\"refresh_token_not_found\",\"msg\":\"Invalid Refresh Token\"}");
            } else {
                tokenVencido = false;
                responder(x, 200, "{\"access_token\":\"A2\",\"refresh_token\":\"R2\",\"user\":{\"id\":\"u-1\"}}");
            }
        } else if (tokenVencido) {
            responder(x, 401, "{\"code\":\"PGRST303\",\"message\":\"JWT expired\"}");
        } else if (ruta.startsWith("/rest/v1/productos") && x.getRequestMethod().equals("POST")) {
            if (cuerpo.contains("REPETIDO")) {
                responder(x, 409, "{\"code\":\"23505\",\"message\":\"duplicate key value violates unique constraint "
                        + "\\\"productos_codigo_key\\\"\"}");
            } else {
                responder(x, 201, "");
            }
        } else if (ruta.startsWith("/rest/v1/productos")) {
            responder(x, 200, "[{\"id\":\"p1\",\"cambio\":7,\"activo\":true}]");
        } else {
            responder(x, 404, "{\"message\":\"no existe\"}");
        }
    }

    private static void responder(HttpExchange x, int estado, String cuerpo) throws IOException {
        byte[] b = cuerpo.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(estado, b.length == 0 ? -1 : b.length);
        if (b.length > 0) {
            x.getResponseBody().write(b);
        }
        x.close();
    }

    private SupabaseNube nube(String refresh) {
        return new SupabaseNube(url, "sb_publishable_abc", refresh, tokensGuardados::add, HttpClient.newHttpClient());
    }

    @Test
    void iniciaSesionYGuardaElRefreshToken() throws Exception {
        Nube.Sesion s = nube(null).iniciarSesion(" caja@x ", "secreta");
        assertEquals("u-1", s.usuarioId());
        assertEquals(List.of("R1"), tokensGuardados);
        assertTrue(vistas.get(0).contains("apikey=sb_publishable_abc"));
        assertTrue(vistas.get(0).contains("\"email\":\"caja@x\""), "correo sin espacios");
    }

    @Test
    void contrasenaIncorrecta() {
        NubeException e = assertThrows(NubeException.class, () -> nube(null).iniciarSesion("caja@x", "mala"));
        assertEquals("Correo o contraseña incorrectos.", e.getMessage());
    }

    @Test
    void consultaYGuardaConSesionYUpsert() throws Exception {
        SupabaseNube n = nube("R0");
        List<Map<String, Object>> r = n.consultar("productos", "select=id&cambio=gt.0");
        assertEquals(7L, r.get(0).get("cambio"));
        assertEquals(1, renovaciones.get(), "sin access token, primero renueva con el refresh guardado");
        assertEquals(List.of("R2"), tokensGuardados, "el refresh token rota y se guarda");
        n.guardar("productos", List.of(Map.of("id", "p1", "codigo", "7501")), "id");
        String post = vistas.get(vistas.size() - 1);
        assertTrue(post.startsWith("POST /rest/v1/productos?on_conflict=id"), post);
        assertTrue(post.contains("auth=Bearer A2"), post);
        assertTrue(post.contains("prefer=resolution=merge-duplicates,return=minimal"), post);
        n.guardar("productos", List.of(), "id");
        assertEquals(post, vistas.get(vistas.size() - 1), "lote vacío: no se envía nada");
    }

    @Test
    void siElTokenVenceLoRenuevaYRepite() throws Exception {
        SupabaseNube n = nube("R0");
        n.consultar("productos", "select=id");
        tokenVencido = true;
        assertEquals(1, n.consultar("productos", "select=id").size());
        assertEquals(2, renovaciones.get());
    }

    @Test
    void sesionRevocadaPideVolverAVincular() {
        NubeException e = assertThrows(NubeException.class, () -> nube("REVOCADO").consultar("productos", "select=id"));
        assertTrue(e.sesionVencida());
        assertTrue(e.getMessage().contains("Configuración → Nube"));
    }

    @Test
    void duplicadoYSinConexion() throws Exception {
        SupabaseNube n = nube("R0");
        NubeException dup = assertThrows(NubeException.class,
                () -> n.guardar("productos", List.of(Map.of("id", "p2", "codigo", "REPETIDO")), "id"));
        assertTrue(dup.esDuplicado());
        servidor.stop(0);
        NubeException sin = assertThrows(NubeException.class, () -> n.consultar("productos", "select=id"));
        assertTrue(sin.sinConexion(), sin.getMessage());
    }
}
