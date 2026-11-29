package com.fgsistemas.pos.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonTest {

    @Test
    void escribeYLeeIgual() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nombre", "Doña \"Mary\" \\ \n\t🍞");
        m.put("saldo", -2500L);
        m.put("activo", true);
        m.put("nada", null);
        m.put("lista", Arrays.asList(1L, "dos", false, null));
        m.put("decimal", new BigDecimal("12.50"));
        String json = Json.escribir(List.of(m));
        assertEquals(List.of(m), Json.leer(json));
    }

    @Test
    void leeLoQueMandaSupabase() {
        List<Map<String, Object>> filas = Json.leerLista(
                "[{\"id\":\"9b0f\",\"cambio\":42,\"actualizado_en\":\"2026-11-29T18:42:43.123456+00:00\","
                        + "\"activo\":false,\"categoria_id\":null,\"x\":\"\\u00e1\\/\"} ]");
        Map<String, Object> f = filas.get(0);
        assertEquals(42L, f.get("cambio"));
        assertEquals(false, f.get("activo"));
        assertEquals(null, f.get("categoria_id"));
        assertEquals("á/", f.get("x"));
        assertEquals(Map.of(), Json.leerObjeto(" {} "));
        assertEquals(new BigDecimal("1E+3"), Json.leer("1E+3"));
    }

    @Test
    void rechazaJsonRoto() {
        assertThrows(IllegalArgumentException.class, () -> Json.leer("{\"a\":1"));
        assertThrows(IllegalArgumentException.class, () -> Json.leer("[1,]x"));
        assertThrows(IllegalArgumentException.class, () -> Json.leer("{\"a\":1} sobra"));
        assertThrows(IllegalArgumentException.class, () -> Json.escribir(1.5), "nunca double (dinero)");
    }
}
