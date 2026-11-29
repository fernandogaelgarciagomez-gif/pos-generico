package com.fgsistemas.pos.model;

/**
 * La tienda a la que pertenece esta caja (una pos.db = una tienda). Ver docs/07-multitienda-y-nube.md.
 *
 * @param uuid      identificador global; al vincular la caja con la nube se reemplaza por el de la nube
 * @param nombre    nombre corto para distinguirla ("Centro", "Tienda 2")
 * @param vinculada si ya está conectada a la nube
 */
public record Tienda(String uuid, String nombre, boolean vinculada) {
}
