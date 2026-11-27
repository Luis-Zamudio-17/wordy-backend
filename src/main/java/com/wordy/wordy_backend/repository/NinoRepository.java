package com.wordy.wordy_backend.repository;

import org.springframework.stereotype.Repository;

import javax.sql.DataSource;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NinoRepository.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/repository/NinoRepository.java
 *
 * Datos generales del niño que comparten la WEB y la app ANDROID (mismo JDBC que CuentosRepository):
 *   - estrellas y racha que se muestran en la pantalla de inicio
 *   - vinculación tutor -> niño (Control Parental)
 *
 * TABLAS: PERFIL_NINO (id_nino = USUARIO.id_usuario), USUARIO, PROGRESO_CUENTO
 *
 * Estrellas que se muestran = PERFIL_NINO.estrellas_total (las suma Aprende palabras)
 *                           + SUM(PROGRESO_CUENTO.estrellas_ganadas) (Cuenta cuentos no toca estrellas_total).
 */
@Repository
public class NinoRepository {

    public static final int ROL_TUTOR = 1;
    public static final int ROL_NINO = 3;

    private final DataSource dataSource;

    public NinoRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    private Connection conexion() throws SQLException {
        return dataSource.getConnection();
    }

    /** Resumen del niño o null si la cuenta no tiene PERFIL_NINO. */
    public static class Resumen {
        public int idNino, estrellas, racha, rachaGuardada;
        public String nombre, usuario, estado;
        public Integer idTutor;
        public LocalDate ultimoDia;
    }

    /** Usuario encontrado por nombre de usuario (para vincular). */
    public static class Cuenta {
        public int idUsuario, idRol, activo;
        public String nombre, usuario, correo, contrasena;
    }

    // ------------------------------------------------------------------ lectura
    public Resumen resumen(int idNino) throws SQLException {
        String sql = "SELECT p.id_nino, p.id_tutor, p.estado_vinculacion, p.estrellas_total, p.racha_dias, "
                   + "p.ultimo_dia_jugado, u.nombre, u.nombre_usuario, "
                   + "(SELECT COALESCE(SUM(pc.estrellas_ganadas), 0) FROM PROGRESO_CUENTO pc "
                   + "  WHERE pc.id_nino = p.id_nino AND pc.estado = 'COMPLETADO') AS estrellas_cuentos "
                   + "FROM PERFIL_NINO p JOIN USUARIO u ON u.id_usuario = p.id_nino WHERE p.id_nino = ?";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) { return null; }
                Resumen r = new Resumen();
                r.idNino = rs.getInt("id_nino");
                int tutor = rs.getInt("id_tutor");
                r.idTutor = rs.wasNull() ? null : Integer.valueOf(tutor);
                r.estado = rs.getString("estado_vinculacion");
                r.estrellas = rs.getInt("estrellas_total") + rs.getInt("estrellas_cuentos");
                Date d = rs.getDate("ultimo_dia_jugado");
                r.ultimoDia = d == null ? null : d.toLocalDate();
                r.rachaGuardada = rs.getInt("racha_dias");
                r.racha = rachaVigente(r.rachaGuardada, r.ultimoDia, LocalDate.now());
                r.nombre = rs.getString("nombre");
                r.usuario = rs.getString("nombre_usuario");
                return r;
            }
        }
    }

    /** La racha sigue viva si jugó hoy o ayer; si no, es 0 (misma regla que app.js de la web). */
    public static int rachaVigente(int guardada, LocalDate ultimo, LocalDate hoy) {
        if (ultimo == null) { return 0; }
        return (ultimo.equals(hoy) || ultimo.equals(hoy.minusDays(1))) ? guardada : 0;
    }

    public Cuenta cuentaPorUsuario(String nombreUsuario) throws SQLException {
        String sql = "SELECT id_usuario, id_rol, activo, nombre, nombre_usuario, correo, contrasena_hash "
                   + "FROM USUARIO WHERE LOWER(nombre_usuario) = LOWER(?)";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setString(1, nombreUsuario);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) { return null; }
                Cuenta c = new Cuenta();
                c.idUsuario = rs.getInt("id_usuario");
                c.idRol = rs.getInt("id_rol");
                c.activo = rs.getInt("activo");
                c.nombre = rs.getString("nombre");
                c.usuario = rs.getString("nombre_usuario");
                c.correo = rs.getString("correo");
                c.contrasena = rs.getString("contrasena_hash");
                return c;
            }
        }
    }

    public Integer rolDe(int idUsuario) throws SQLException {
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement("SELECT id_rol FROM USUARIO WHERE id_usuario = ?")) {
            ps.setInt(1, idUsuario);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Integer.valueOf(rs.getInt(1)) : null;
            }
        }
    }

    /** id de los niños vinculados a un tutor. */
    public List<Integer> ninosDeTutor(int idTutor) throws SQLException {
        List<Integer> l = new ArrayList<Integer>();
        String sql = "SELECT id_nino FROM PERFIL_NINO WHERE id_tutor = ? AND estado_vinculacion = 'VINCULADO' "
                   + "ORDER BY fecha_vinculacion, id_nino";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idTutor);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) { l.add(rs.getInt(1)); }
            }
        }
        return l;
    }

    // ------------------------------------------------------------------ escritura
    /** Crea el perfil del niño si no existe (estado PENDIENTE, estrellas 0: los defaults de la tabla). */
    public void crearPerfilSiFalta(int idNino) throws SQLException {
        try (Connection cn = conexion()) {
            try (PreparedStatement ps = cn.prepareStatement("SELECT 1 FROM PERFIL_NINO WHERE id_nino = ?")) {
                ps.setInt(1, idNino);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { return; } }
            }
            try (PreparedStatement ps = cn.prepareStatement(
                    "INSERT INTO PERFIL_NINO (id_nino, estado_vinculacion, estrellas_total, racha_dias, fecha_actualizacion) "
                  + "VALUES (?, 'PENDIENTE', 0, 0, ?)")) {
                ps.setInt(1, idNino);
                ps.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
                ps.executeUpdate();
            }
        }
    }

    /**
     * Marca HOY como día jugado y devuelve la racha nueva.
     * Jugó hoy -> no cambia; jugó ayer -> +1; si no -> 1.
     */
    public int registrarDia(int idNino, LocalDate hoy) throws SQLException {
        Resumen r = resumen(idNino);
        if (r == null) { return 0; }
        int guardada = r.rachaGuardada;
        if (hoy.equals(r.ultimoDia)) { return guardada; }
        int nueva = hoy.minusDays(1).equals(r.ultimoDia) ? guardada + 1 : 1;
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement(
                     "UPDATE PERFIL_NINO SET racha_dias = ?, ultimo_dia_jugado = ?, fecha_actualizacion = ? WHERE id_nino = ?")) {
            ps.setInt(1, nueva);
            ps.setDate(2, Date.valueOf(hoy));
            ps.setTimestamp(3, new Timestamp(System.currentTimeMillis()));
            ps.setInt(4, idNino);
            ps.executeUpdate();
        }
        return nueva;
    }

    /** Asocia el niño al tutor (cumple el CHECK ck_perfil_vinculo: id_tutor NOT NULL + VINCULADO). */
    public void vincular(int idNino, int idTutor) throws SQLException {
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement(
                     "UPDATE PERFIL_NINO SET id_tutor = ?, estado_vinculacion = 'VINCULADO', fecha_vinculacion = ?, "
                   + "fecha_actualizacion = ? WHERE id_nino = ?")) {
            Timestamp ahora = new Timestamp(System.currentTimeMillis());
            ps.setInt(1, idTutor);
            ps.setTimestamp(2, ahora);
            ps.setTimestamp(3, ahora);
            ps.setInt(4, idNino);
            ps.executeUpdate();
        }
    }

    /** Resumen en forma de mapa (lo que viaja en JSON). */
    public static Map<String, Object> aMapa(Resumen r) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("idUsuario", r.idNino);
        m.put("nombre", r.nombre);
        m.put("usuario", r.usuario);
        m.put("estrellas", r.estrellas);
        m.put("racha", r.racha);
        m.put("ultimoDia", r.ultimoDia == null ? null : r.ultimoDia.toString());
        m.put("vinculado", "VINCULADO".equals(r.estado));
        return m;
    }
}
