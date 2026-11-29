package com.fgsistemas.pos.dao;

import com.fgsistemas.pos.model.Tienda;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Datos de la tienda de esta caja (tabla {@code tienda}, un solo renglón, creado por la migración V4). */
public class TiendaDao {

    public Tienda obtener(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, nombre, vinculada FROM tienda WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                throw new SQLException("Falta el renglón de la tienda (migración V4)");
            }
            return new Tienda(rs.getString(1), rs.getString(2), rs.getInt(3) == 1);
        }
    }

    public void cambiarNombre(Connection c, String nombre) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE tienda SET nombre = ? WHERE id = 1")) {
            ps.setString(1, nombre.trim());
            ps.executeUpdate();
        }
    }
}
