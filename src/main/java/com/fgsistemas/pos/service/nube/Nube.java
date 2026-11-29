package com.fgsistemas.pos.service.nube;

import java.util.List;
import java.util.Map;

/**
 * Lo que la caja necesita de la nube. En producción es {@link SupabaseNube} (API REST de Supabase); en las pruebas,
 * una nube en memoria que imita sus reglas.
 */
public interface Nube {

    /** Sesión de la cuenta técnica de la caja. */
    record Sesion(String usuarioId, String accessToken, String refreshToken) {
    }

    /** Entra con correo y contraseña (solo al vincular; después se usa el refresh token). */
    Sesion iniciarSesion(String correo, String contrasena) throws NubeException;

    /**
     * Lee renglones. {@code filtros} va en formato PostgREST, p. ej.
     * {@code "select=id,nombre&cambio=gt.10&order=cambio&limit=1000"}.
     */
    List<Map<String, Object>> consultar(String tabla, String filtros) throws NubeException;

    /**
     * Alta o cambio por llave (upsert). {@code llaves}: columnas de la llave separadas por coma ("id" o
     * "producto_id,tienda_id"). Si en la nube ya hay un cambio más nuevo, la nube lo ignora (gana el último).
     */
    void guardar(String tabla, List<Map<String, Object>> filas, String llaves) throws NubeException;
}
