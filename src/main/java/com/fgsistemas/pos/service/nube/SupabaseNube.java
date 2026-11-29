package com.fgsistemas.pos.service.nube;

import com.fgsistemas.pos.service.Certificados;
import com.fgsistemas.pos.util.Json;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;

/**
 * Nube real: API REST de Supabase (Auth + PostgREST) con Java {@link HttpClient}, sin librerías externas.
 * <p>
 * La caja entra con la llave publishable (pública) + la sesión de su cuenta técnica. El refresh token rota en cada
 * renovación: se avisa por {@code alNuevoRefreshToken} para guardarlo en la BD local.
 */
public class SupabaseNube implements Nube {

    private static final Duration CONECTAR = Duration.ofSeconds(15);
    private static final Duration ESPERA = Duration.ofSeconds(60);

    private final String base;
    private final String llave;
    private final HttpClient http;
    private final Consumer<String> alNuevoRefreshToken;
    private String accessToken;
    private String refreshToken;

    public SupabaseNube(String url, String llave, String refreshToken, Consumer<String> alNuevoRefreshToken) {
        this(url, llave, refreshToken, alNuevoRefreshToken, HttpClient.newBuilder()
                .sslContext(Certificados.contexto())
                .connectTimeout(CONECTAR)
                .build());
    }

    SupabaseNube(String url, String llave, String refreshToken, Consumer<String> alNuevoRefreshToken,
                 HttpClient http) {
        String u = url.trim();
        this.base = u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
        this.llave = llave.trim();
        this.refreshToken = refreshToken;
        this.alNuevoRefreshToken = alNuevoRefreshToken == null ? t -> { } : alNuevoRefreshToken;
        this.http = http;
    }

    // ------------------------------------------------------------------ sesión

    @Override
    public synchronized Sesion iniciarSesion(String correo, String contrasena) throws NubeException {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("email", correo.trim());
        cuerpo.put("password", contrasena);
        return tomarSesion(enviar(peticion("/auth/v1/token?grant_type=password", false)
                .POST(HttpRequest.BodyPublishers.ofString(Json.escribir(cuerpo))), true));
    }

    private synchronized void renovar() throws NubeException {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new NubeException("La caja no tiene sesión con la nube. Vincúlala en Configuración → Nube.", 401,
                    "sesion_vencida");
        }
        Map<String, Object> cuerpo = Map.of("refresh_token", refreshToken);
        try {
            tomarSesion(enviar(peticion("/auth/v1/token?grant_type=refresh_token", false)
                    .POST(HttpRequest.BodyPublishers.ofString(Json.escribir(cuerpo))), true));
        } catch (NubeException e) {
            if (e.estado() == 400 || e.estado() == 401 || e.estado() == 403) {
                throw new NubeException("La sesión de la caja con la nube venció o se cerró. Vuelve a vincularla en "
                        + "Configuración → Nube (pide la contraseña de la cuenta de la caja).", e.estado(),
                        "sesion_vencida");
            }
            throw e;
        }
    }

    private Sesion tomarSesion(String respuesta) throws NubeException {
        Map<String, Object> m;
        try {
            m = Json.leerObjeto(respuesta);
        } catch (IllegalArgumentException e) {
            throw new NubeException("La nube respondió algo inesperado al iniciar sesión.", e);
        }
        Object access = m.get("access_token");
        Object refresh = m.get("refresh_token");
        Object user = m.get("user") instanceof Map<?, ?> u ? u.get("id") : null;
        if (!(access instanceof String) || !(refresh instanceof String)) {
            throw new NubeException("La nube no entregó la sesión.", 200, "");
        }
        accessToken = (String) access;
        refreshToken = (String) refresh;
        alNuevoRefreshToken.accept(refreshToken);
        return new Sesion(user == null ? null : user.toString(), accessToken, refreshToken);
    }

    // ------------------------------------------------------------------ datos

    @Override
    public List<Map<String, Object>> consultar(String tabla, String filtros) throws NubeException {
        String ruta = "/rest/v1/" + tabla + (filtros == null || filtros.isBlank() ? "" : "?" + filtros);
        String r = conSesion(() -> peticion(ruta, true).GET());
        try {
            return Json.leerLista(r);
        } catch (IllegalArgumentException e) {
            throw new NubeException("La nube respondió algo inesperado al leer " + tabla + ".", e);
        }
    }

    @Override
    public void guardar(String tabla, List<Map<String, Object>> filas, String llaves) throws NubeException {
        if (filas.isEmpty()) {
            return;
        }
        String json = Json.escribir(filas);
        String ruta = "/rest/v1/" + tabla + "?on_conflict=" + URLEncoder.encode(llaves, StandardCharsets.UTF_8);
        conSesion(() -> peticion(ruta, true)
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    @FunctionalInterface
    private interface Peticion {
        HttpRequest.Builder armar() throws NubeException;
    }

    /** Hace la petición con la sesión; si venció (401), la renueva una vez y repite. */
    private String conSesion(Peticion p) throws NubeException {
        if (accessToken == null) {
            renovar();
        }
        try {
            return enviar(p.armar(), false);
        } catch (NubeException e) {
            if (e.estado() != 401) {
                throw e;
            }
        }
        renovar();
        return enviar(p.armar(), false);
    }

    private HttpRequest.Builder peticion(String ruta, boolean conToken) throws NubeException {
        URI uri;
        try {
            uri = URI.create(base + ruta);
        } catch (IllegalArgumentException e) {
            throw new NubeException("La dirección de la nube no es válida: " + base, e);
        }
        HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                .timeout(ESPERA)
                .header("apikey", llave)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json");
        if (conToken && accessToken != null) {
            b.header("Authorization", "Bearer " + accessToken);
        }
        return b;
    }

    private String enviar(HttpRequest.Builder b, boolean esAuth) throws NubeException {
        HttpResponse<String> r;
        try {
            r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new NubeException("La nube tardó demasiado en responder (internet lento).", e);
        } catch (UnknownHostException | ConnectException e) {
            throw new NubeException("Sin conexión con la nube (¿hay internet?).", e);
        } catch (SSLException e) {
            throw new NubeException("No se pudo verificar la conexión segura con la nube (revisa la fecha y hora de "
                    + "la PC, o el antivirus).", e);
        } catch (IOException e) {
            throw new NubeException("Sin conexión con la nube: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NubeException("Se canceló la conexión con la nube.", e);
        }
        if (r.statusCode() / 100 == 2) {
            return r.body();
        }
        throw error(r.statusCode(), r.body(), esAuth);
    }

    static NubeException error(int estado, String cuerpo, boolean esAuth) {
        String codigo = "";
        String detalle = "";
        try {
            Map<String, Object> m = Json.leerObjeto(cuerpo);
            Object c = m.containsKey("error_code") ? m.get("error_code") : m.get("code");
            codigo = c == null ? "" : c.toString();
            if (m.get("error") instanceof String err && codigo.matches("\\d*")) {
                codigo = err;                   // {"error":"invalid_grant", ...}
            }
            for (String k : new String[]{"message", "msg", "error_description", "details"}) {
                if (m.get(k) instanceof String s && !s.isBlank()) {
                    detalle = s;
                    break;
                }
            }
        } catch (RuntimeException ignorado) {
            detalle = cuerpo == null ? "" : cuerpo.substring(0, Math.min(200, cuerpo.length()));
        }
        String mensaje;
        if (esAuth && ("invalid_credentials".equals(codigo) || "invalid_grant".equals(codigo) && estado == 400
                && detalle.toLowerCase().contains("credentials"))) {
            mensaje = "Correo o contraseña incorrectos.";
        } else if ("23505".equals(codigo)) {
            mensaje = "Dato repetido en la nube: " + detalle;
        } else if ("42501".equals(codigo) || estado == 403) {
            mensaje = "La nube no dio permiso (" + detalle + "). Revisa que la cuenta sea la de esta tienda.";
        } else if (estado == 401) {
            mensaje = "La nube pidió iniciar sesión de nuevo.";
        } else if (estado == 404) {
            mensaje = "No se encontró en la nube (¿dirección correcta?): " + detalle;
        } else if (estado >= 500) {
            mensaje = "La nube tuvo un problema (" + estado + "). Se reintentará solo.";
        } else {
            mensaje = "La nube respondió " + estado + ": " + detalle;
        }
        return new NubeException(mensaje, estado, codigo);
    }
}
