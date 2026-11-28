package com.fgsistemas.pos.service;

import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Decisiones 88 y 89: mensajes de conexión claros y códigos de barras guardados como número en Excel. */
class CodigosYConexionTest {

    @Test
    void codigoGuardadoComoNumeroSeLeeCompleto() throws IOException {
        try (XSSFWorkbook libro = new XSSFWorkbook()) {
            Row r = libro.createSheet("Inventario").createRow(0);
            r.createCell(0).setCellValue(7501055361540d);   // EAN-13 como número ("General" lo muestra 7.50106E+12)
            r.createCell(1).setCellValue(75007614d);
            r.createCell(2).setCellValue("RE03");
            r.createCell(3).setCellValue(18.5d);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            assertEquals("7.50106E+12", fmt.formatCellValue(r.getCell(0)), "así lo leía antes");
            assertEquals("7501055361540", ImportacionService.texto(r, 0, fmt));
            assertEquals("75007614", ImportacionService.texto(r, 1, fmt));
            assertEquals("RE03", ImportacionService.texto(r, 2, fmt));
            assertEquals("18.5", ImportacionService.texto(r, 3, fmt));
        }
    }

    @Test
    void explicaLaCausaDeLaFallaDeConexion() {
        assertTrue(ActualizacionService.explicar(new IOException(new UnknownHostException("github.com")))
                .startsWith("Sin internet"));
        assertTrue(ActualizacionService.explicar(new IOException(new javax.net.ssl.SSLHandshakeException(
                "PKIX path building failed"))).contains("FECHA y HORA"));
        assertTrue(ActualizacionService.explicar(new IOException(new CertificateException("x")))
                .contains("certificado"));
        assertTrue(ActualizacionService.explicar(new java.net.ConnectException("refused")).contains("firewall"));
        assertTrue(ActualizacionService.explicar(new java.net.http.HttpTimeoutException("t")).contains("tardó"));
        assertTrue(ActualizacionService.explicar(new IOException("raro")).contains("Detalle: IOException: raro"));
    }

    @Test
    void elContextoTlsSeArmaConLosDosAlmacenes() {
        assertEquals("TLS", Certificados.contexto().getProtocol());
    }
}
