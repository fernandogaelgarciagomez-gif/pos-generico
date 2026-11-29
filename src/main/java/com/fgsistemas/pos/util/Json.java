package com.fgsistemas.pos.util;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON mínimo para hablar con la nube, sin librerías externas (decisión 99: la sincronización no agrega librerías,
 * así llega por la actualización automática).
 * <ul>
 *   <li>Escribe: {@code Map}, {@code List}, {@code String}, números, {@code Boolean} y {@code null}.</li>
 *   <li>Lee: objetos → {@code LinkedHashMap<String, Object>}, arreglos → {@code ArrayList}, enteros → {@code Long},
 *       decimales → {@code BigDecimal}, {@code Boolean}, {@code String} y {@code null}.</li>
 * </ul>
 */
public final class Json {

    private Json() {
    }

    // ------------------------------------------------------------------ escribir

    public static String escribir(Object valor) {
        StringBuilder sb = new StringBuilder();
        escribir(sb, valor);
        return sb.toString();
    }

    private static void escribir(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            cadena(sb, s);
        } else if (v instanceof Boolean || v instanceof Long || v instanceof Integer || v instanceof Short) {
            sb.append(v);
        } else if (v instanceof BigDecimal d) {
            sb.append(d.toPlainString());
        } else if (v instanceof Number n) {
            throw new IllegalArgumentException("Número no permitido en JSON del POS (usar long o BigDecimal): " + n);
        } else if (v instanceof Map<?, ?> m) {
            sb.append('{');
            Iterator<? extends Map.Entry<?, ?>> it = m.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<?, ?> e = it.next();
                cadena(sb, String.valueOf(e.getKey()));
                sb.append(':');
                escribir(sb, e.getValue());
                if (it.hasNext()) {
                    sb.append(',');
                }
            }
            sb.append('}');
        } else if (v instanceof Iterable<?> lista) {
            sb.append('[');
            boolean primero = true;
            for (Object o : lista) {
                if (!primero) {
                    sb.append(',');
                }
                escribir(sb, o);
                primero = false;
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("Tipo no soportado en JSON: " + v.getClass().getName());
        }
    }

    private static void cadena(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------ leer

    public static Object leer(String texto) {
        Lector l = new Lector(texto);
        l.espacios();
        Object v = l.valor();
        l.espacios();
        if (l.i < texto.length()) {
            throw l.error("Sobra texto después del JSON");
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> leerObjeto(String texto) {
        Object v = leer(texto);
        if (!(v instanceof Map)) {
            throw new IllegalArgumentException("Se esperaba un objeto JSON");
        }
        return (Map<String, Object>) v;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> leerLista(String texto) {
        Object v = leer(texto);
        if (!(v instanceof List)) {
            throw new IllegalArgumentException("Se esperaba un arreglo JSON");
        }
        return (List<Map<String, Object>>) v;
    }

    private static final class Lector {
        private final String s;
        private int i;

        Lector(String s) {
            this.s = s;
        }

        IllegalArgumentException error(String msg) {
            return new IllegalArgumentException(msg + " (posición " + i + ")");
        }

        void espacios() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        Object valor() {
            if (i >= s.length()) {
                throw error("JSON incompleto");
            }
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> objeto();
                case '[' -> arreglo();
                case '"' -> cadena();
                case 't' -> palabra("true", Boolean.TRUE);
                case 'f' -> palabra("false", Boolean.FALSE);
                case 'n' -> palabra("null", null);
                default -> numero();
            };
        }

        Object palabra(String p, Object v) {
            if (!s.startsWith(p, i)) {
                throw error("Valor inválido");
            }
            i += p.length();
            return v;
        }

        Map<String, Object> objeto() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            espacios();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                espacios();
                if (i >= s.length() || s.charAt(i) != '"') {
                    throw error("Se esperaba el nombre de un campo");
                }
                String clave = cadena();
                espacios();
                esperar(':');
                espacios();
                m.put(clave, valor());
                espacios();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                esperar('}');
                return m;
            }
        }

        List<Object> arreglo() {
            List<Object> l = new ArrayList<>();
            i++;
            espacios();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return l;
            }
            while (true) {
                espacios();
                l.add(valor());
                espacios();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                esperar(']');
                return l;
            }
        }

        void esperar(char c) {
            if (i >= s.length() || s.charAt(i) != c) {
                throw error("Se esperaba '" + c + "'");
            }
            i++;
        }

        String cadena() {
            i++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (i >= s.length()) {
                    throw error("Texto sin cerrar");
                }
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (i >= s.length()) {
                    throw error("Escape incompleto");
                }
                char e = s.charAt(i++);
                switch (e) {
                    case '"', '\\', '/' -> sb.append(e);
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (i + 4 > s.length()) {
                            throw error("Escape \\u incompleto");
                        }
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                    }
                    default -> throw error("Escape inválido");
                }
            }
        }

        Object numero() {
            int ini = i;
            if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
                i++;
            }
            boolean decimal = false;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (Character.isDigit(c)) {
                    i++;
                } else if (c == '.' || c == 'e' || c == 'E' || c == '-' || c == '+') {
                    decimal = true;
                    i++;
                } else {
                    break;
                }
            }
            String t = s.substring(ini, i);
            if (t.isEmpty() || t.equals("-")) {
                throw error("Valor inválido");
            }
            try {
                return decimal ? new BigDecimal(t) : (Object) Long.parseLong(t);
            } catch (NumberFormatException ex) {
                return new BigDecimal(t);
            }
        }
    }
}
