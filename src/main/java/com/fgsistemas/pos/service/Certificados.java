package com.fgsistemas.pos.service;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Conexiones https de las actualizaciones (decisión 88). Confía en un certificado si lo acepta CUALQUIERA de:
 * <ul>
 *   <li>los certificados de <b>Java</b> incluidos en el programa ({@code runtime\lib\security\cacerts}): sirven en
 *       un Windows recién instalado, que todavía no ha bajado los certificados raíz que usa GitHub (Windows los
 *       baja hasta que el navegador visita un sitio que los necesita);</li>
 *   <li>los certificados de <b>Windows</b>: sirven cuando el antivirus (Avast, ESET…) revisa las conexiones
 *       seguras con su propio certificado, que solo está en Windows.</li>
 * </ul>
 */
public final class Certificados {

    private static final Logger LOG = Logger.getLogger(Certificados.class.getName());

    private Certificados() {
    }

    /** Contexto TLS con los dos almacenes; si algo falla al prepararlo, el predeterminado de Java. */
    public static SSLContext contexto() {
        List<X509TrustManager> gestores = new ArrayList<>();
        agregarJava(gestores);
        agregarWindows(gestores);
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            if (gestores.isEmpty()) {
                ctx.init(null, null, null);
            } else {
                ctx.init(null, new TrustManager[]{new Combinado(gestores)}, null);
            }
            return ctx;
        } catch (GeneralSecurityException e) {
            LOG.log(Level.WARNING, "No se pudo preparar TLS combinado; se usa el de Java", e);
            try {
                return SSLContext.getDefault();
            } catch (GeneralSecurityException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    private static void agregarJava(List<X509TrustManager> gestores) {
        try {
            Path cacerts = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts");
            if (Files.exists(cacerts)) {
                KeyStore ks = KeyStore.getInstance(cacerts.toFile(), (char[]) null);
                agregar(gestores, ks);
            }
        } catch (Exception e) {
            LOG.log(Level.INFO, "Sin certificados de Java: " + e);
        }
    }

    private static void agregarWindows(List<X509TrustManager> gestores) {
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            return;
        }
        try {
            KeyStore ks = KeyStore.getInstance("Windows-ROOT");
            ks.load(null, null);
            agregar(gestores, ks);
        } catch (Exception e) {
            LOG.log(Level.INFO, "Sin certificados de Windows: " + e);
        }
    }

    private static void agregar(List<X509TrustManager> gestores, KeyStore ks) throws GeneralSecurityException {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager x) {
                gestores.add(x);
            }
        }
    }

    /** Acepta si alguno de los gestores acepta. */
    static final class Combinado implements X509TrustManager {
        private final List<X509TrustManager> gestores;

        Combinado(List<X509TrustManager> gestores) {
            this.gestores = List.copyOf(gestores);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] cadena, String tipo) throws CertificateException {
            revisar(cadena, tipo, true);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] cadena, String tipo) throws CertificateException {
            revisar(cadena, tipo, false);
        }

        private void revisar(X509Certificate[] cadena, String tipo, boolean cliente) throws CertificateException {
            CertificateException ultimo = null;
            for (X509TrustManager g : gestores) {
                try {
                    if (cliente) {
                        g.checkClientTrusted(cadena, tipo);
                    } else {
                        g.checkServerTrusted(cadena, tipo);
                    }
                    return;
                } catch (CertificateException e) {
                    ultimo = e;
                }
            }
            throw ultimo != null ? ultimo : new CertificateException("Sin certificados de confianza");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return gestores.stream().flatMap(g -> Arrays.stream(g.getAcceptedIssuers()))
                    .toArray(X509Certificate[]::new);
        }
    }
}
