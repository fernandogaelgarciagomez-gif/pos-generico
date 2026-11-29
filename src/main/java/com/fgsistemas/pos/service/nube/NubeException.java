package com.fgsistemas.pos.service.nube;

/** Error al hablar con la nube, con un mensaje que se le puede mostrar al usuario. */
public class NubeException extends Exception {

    /** Código HTTP (0 si no hubo respuesta: sin internet, DNS, certificado…). */
    private final int estado;
    /** Código de Postgres/Supabase si lo hubo (p. ej. 23505 duplicado, 42501 sin permiso, invalid_credentials). */
    private final String codigo;

    public NubeException(String mensaje, int estado, String codigo) {
        super(mensaje);
        this.estado = estado;
        this.codigo = codigo == null ? "" : codigo;
    }

    public NubeException(String mensaje, Throwable causa) {
        super(mensaje, causa);
        this.estado = 0;
        this.codigo = "";
    }

    public int estado() {
        return estado;
    }

    public String codigo() {
        return codigo;
    }

    public boolean sinConexion() {
        return estado == 0;
    }

    /** Llave repetida en la nube (otro producto con el mismo código, otra categoría con el mismo nombre…). */
    public boolean esDuplicado() {
        return "23505".equals(codigo);
    }

    /** La sesión de la caja ya no sirve: hay que volver a vincular con la contraseña. */
    public boolean sesionVencida() {
        return "sesion_vencida".equals(codigo);
    }
}
