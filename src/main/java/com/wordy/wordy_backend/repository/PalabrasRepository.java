package com.wordy.wordy_backend.repository;

import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PalabrasRepository.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/repository/PalabrasRepository.java
 *
 * Acceso a Azure SQL (WordyDB) para el módulo APRENDE PALABRAS, con JDBC puro sobre el
 * DataSource que Spring ya arma con application.properties (igual que CuentosRepository).
 *
 * TABLAS QUE LEE:     CONTENIDO, PALABRA, EJERCICIO, OPCION_EJERCICIO, MODULO, NIVEL
 * TABLAS QUE ESCRIBE: INTENTO              (cada respuesta del niño)
 *                     PROGRESO_EJERCICIO   (intentos y si ya lo completó)
 *                     PALABRA_DESBLOQUEADA (palabras de "Mis palabras" / Diccionario del gusanito)
 *                     PROGRESO_MODULO      (estrellas y nivel actual del módulo)
 *                     PERFIL_NINO          (estrellas_total)
 *
 * Relación: PALABRA.id_palabra = CONTENIDO.id_contenido = EJERCICIO.id_contenido
 * Solo se usa contenido APROBADO (lo que ya revisó el psicopedagogo en Avalamiento).
 */
@Repository
public class PalabrasRepository {

    public static final String SILABAS = "SILABAS";
    public static final String SELECCION = "SELECCION_MULTIPLE";
    public static final String IMAGEN = "IMAGEN_PALABRA";
    private static final String CODIGO_MODULO = "APRENDE_PALABRAS";

    private final DataSource dataSource;

    public PalabrasRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    private Connection conexion() throws SQLException {
        return dataSource.getConnection();
    }

    private static Timestamp ahora() {
        return new Timestamp(System.currentTimeMillis());
    }

    // ------------------------------------------------------------------ clases de datos
    public static class Palabra {
        public int id, nivel;
        public String palabra, significado, frase, urlImagen, urlAudio;
    }

    public static class Opcion {
        public int id;
        public String texto;
        public boolean correcta;
    }

    public static class Ejercicio {
        public int id, idPalabra, nivel;
        public String tipo, enunciado, frase, respuestaCorrecta, urlImagen, palabra;
        public List<Opcion> opciones = new ArrayList<Opcion>();
    }

    public static class Desbloqueo {
        public int idPalabra, vecesRepasada;
        public Timestamp fecha, ultimoRepaso;
    }

    // ------------------------------------------------------------------ niño
    /** En WordyDB PERFIL_NINO.id_nino es el mismo número que USUARIO.id_usuario. Null si no tiene perfil. */
    public Integer resolverNino(int idUsuario) throws SQLException {
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement("SELECT id_nino FROM PERFIL_NINO WHERE id_nino = ?")) {
            ps.setInt(1, idUsuario);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Integer.valueOf(rs.getInt(1)) : null;
            }
        }
    }

    // ------------------------------------------------------------------ catálogo
    private static final String BASE_PALABRA =
            "SELECT p.id_palabra, p.palabra, p.significado, p.frase_ejemplo, p.url_imagen, p.url_audio, p.nivel "
          + "FROM PALABRA p JOIN CONTENIDO c ON c.id_contenido = p.id_palabra "
          + "WHERE c.estado = 'APROBADO' AND c.tipo_contenido = 'PALABRA' ";

    private static Palabra leerPalabra(ResultSet rs) throws SQLException {
        Palabra p = new Palabra();
        p.id = rs.getInt("id_palabra");
        p.palabra = rs.getString("palabra");
        p.significado = rs.getString("significado");
        p.frase = rs.getString("frase_ejemplo");
        p.urlImagen = rs.getString("url_imagen");
        p.urlAudio = rs.getString("url_audio");
        p.nivel = rs.getInt("nivel");
        return p;
    }

    /** Todas las palabras aprobadas, ordenadas por nivel y alfabeto. */
    public List<Palabra> palabras() throws SQLException {
        List<Palabra> lista = new ArrayList<Palabra>();
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement(BASE_PALABRA + "ORDER BY p.nivel, p.palabra");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) { lista.add(leerPalabra(rs)); }
        }
        return lista;
    }

    public Palabra palabra(int idPalabra) throws SQLException {
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement(BASE_PALABRA + "AND p.id_palabra = ?")) {
            ps.setInt(1, idPalabra);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? leerPalabra(rs) : null;
            }
        }
    }

    private static final String BASE_EJERCICIO =
            "SELECT e.id_ejercicio, e.id_contenido, e.tipo_ejercicio, e.enunciado, e.frase, e.respuesta_correcta, "
          + "e.url_imagen, p.palabra, p.nivel "
          + "FROM EJERCICIO e JOIN PALABRA p ON p.id_palabra = e.id_contenido "
          + "JOIN CONTENIDO c ON c.id_contenido = p.id_palabra "
          + "WHERE c.estado = 'APROBADO' AND c.tipo_contenido = 'PALABRA' ";

    /** Ejercicios de un nivel (nivel <= 0 = todos los niveles) con sus opciones. 2 consultas. */
    public List<Ejercicio> ejercicios(int nivel) throws SQLException {
        Map<Integer, Ejercicio> porId = new LinkedHashMap<Integer, Ejercicio>();
        String filtro = nivel > 0 ? "AND p.nivel = ? " : "";
        try (Connection cn = conexion()) {
            try (PreparedStatement ps = cn.prepareStatement(BASE_EJERCICIO + filtro + "ORDER BY p.nivel, p.palabra, e.id_ejercicio")) {
                if (nivel > 0) { ps.setInt(1, nivel); }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Ejercicio e = leerEjercicio(rs);
                        porId.put(e.id, e);
                    }
                }
            }
            String sqlO = "SELECT o.id_opcion, o.id_ejercicio, o.texto, o.es_correcta FROM OPCION_EJERCICIO o "
                        + "JOIN EJERCICIO e ON e.id_ejercicio = o.id_ejercicio "
                        + "JOIN PALABRA p ON p.id_palabra = e.id_contenido "
                        + (nivel > 0 ? "WHERE p.nivel = ? " : "") + "ORDER BY o.id_opcion";
            try (PreparedStatement ps = cn.prepareStatement(sqlO)) {
                if (nivel > 0) { ps.setInt(1, nivel); }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Ejercicio e = porId.get(rs.getInt("id_ejercicio"));
                        if (e != null) { e.opciones.add(leerOpcion(rs)); }
                    }
                }
            }
        }
        return new ArrayList<Ejercicio>(porId.values());
    }

    /** Un ejercicio con sus opciones (para validar una respuesta). Null si no existe o no está aprobado. */
    public Ejercicio ejercicio(int idEjercicio) throws SQLException {
        try (Connection cn = conexion()) {
            Ejercicio e = null;
            try (PreparedStatement ps = cn.prepareStatement(BASE_EJERCICIO + "AND e.id_ejercicio = ?")) {
                ps.setInt(1, idEjercicio);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { e = leerEjercicio(rs); }
                }
            }
            if (e == null) { return null; }
            try (PreparedStatement ps = cn.prepareStatement(
                    "SELECT id_opcion, id_ejercicio, texto, es_correcta FROM OPCION_EJERCICIO WHERE id_ejercicio = ? ORDER BY id_opcion")) {
                ps.setInt(1, idEjercicio);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) { e.opciones.add(leerOpcion(rs)); }
                }
            }
            return e;
        }
    }

    private static Ejercicio leerEjercicio(ResultSet rs) throws SQLException {
        Ejercicio e = new Ejercicio();
        e.id = rs.getInt("id_ejercicio");
        e.idPalabra = rs.getInt("id_contenido");
        e.tipo = rs.getString("tipo_ejercicio");
        e.enunciado = rs.getString("enunciado");
        e.frase = rs.getString("frase");
        e.respuestaCorrecta = rs.getString("respuesta_correcta");
        e.urlImagen = rs.getString("url_imagen");
        e.palabra = rs.getString("palabra");
        e.nivel = rs.getInt("nivel");
        return e;
    }

    private static Opcion leerOpcion(ResultSet rs) throws SQLException {
        Opcion o = new Opcion();
        o.id = rs.getInt("id_opcion");
        o.texto = rs.getString("texto");
        o.correcta = rs.getInt("es_correcta") == 1;
        return o;
    }

    // ------------------------------------------------------------------ progreso (lectura)
    public Set<Integer> ejerciciosCompletados(int idNino) throws SQLException {
        Set<Integer> s = new HashSet<Integer>();
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement(
                     "SELECT id_ejercicio FROM PROGRESO_EJERCICIO WHERE id_nino = ? AND completado = 1")) {
            ps.setInt(1, idNino);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) { s.add(rs.getInt(1)); }
            }
        }
        return s;
    }

    public Map<Integer, Desbloqueo> desbloqueadas(int idNino) throws SQLException {
        Map<Integer, Desbloqueo> m = new HashMap<Integer, Desbloqueo>();
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement("SELECT id_palabra, veces_repasada, fecha_desbloqueo, "
                     + "fecha_ultimo_repaso FROM PALABRA_DESBLOQUEADA WHERE id_nino = ?")) {
            ps.setInt(1, idNino);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Desbloqueo d = new Desbloqueo();
                    d.idPalabra = rs.getInt("id_palabra");
                    d.vecesRepasada = rs.getInt("veces_repasada");
                    d.fecha = rs.getTimestamp("fecha_desbloqueo");
                    d.ultimoRepaso = rs.getTimestamp("fecha_ultimo_repaso");
                    m.put(d.idPalabra, d);
                }
            }
        }
        return m;
    }

    /** Aciertos y errores del niño en este módulo (para Control Parental). [aciertos, errores] */
    public int[] contarIntentos(int idNino) throws SQLException {
        int[] r = new int[2];
        String sql = "SELECT i.es_correcta, COUNT(*) FROM INTENTO i "
                   + "JOIN EJERCICIO e ON e.id_ejercicio = i.id_ejercicio "
                   + "JOIN CONTENIDO c ON c.id_contenido = e.id_contenido "
                   + "WHERE i.id_nino = ? AND c.tipo_contenido = 'PALABRA' GROUP BY i.es_correcta";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getInt(1) == 1) { r[0] = rs.getInt(2); } else { r[1] = rs.getInt(2); }
                }
            }
        }
        return r;
    }

    /** Estrellas que lleva en el módulo (PROGRESO_MODULO). */
    public int estrellasModulo(int idNino) throws SQLException {
        String sql = "SELECT pm.estrellas FROM PROGRESO_MODULO pm JOIN MODULO m ON m.id_modulo = pm.id_modulo "
                   + "WHERE pm.id_nino = ? AND m.codigo = ?";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            ps.setString(2, CODIGO_MODULO);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    // ------------------------------------------------------------------ progreso (escritura)
    /**
     * Guarda una respuesta: fila en INTENTO + PROGRESO_EJERCICIO (intentos + 1; completado = 1 si acertó).
     * Si acertó, la palabra queda desbloqueada. Devuelve true si la palabra se desbloqueó en esta respuesta.
     */
    public boolean registrarRespuesta(int idNino, Ejercicio e, String respuesta, boolean correcta) throws SQLException {
        Timestamp t = ahora();
        try (Connection cn = conexion()) {
            insertarIntento(cn, idNino, e.id, respuesta, correcta, t);

            boolean existe;
            try (PreparedStatement ps = cn.prepareStatement(
                    "SELECT 1 FROM PROGRESO_EJERCICIO WHERE id_nino = ? AND id_ejercicio = ?")) {
                ps.setInt(1, idNino);
                ps.setInt(2, e.id);
                try (ResultSet rs = ps.executeQuery()) { existe = rs.next(); }
            }
            if (existe) {
                String upd = "UPDATE PROGRESO_EJERCICIO SET intentos = intentos + 1, fecha_ultimo = ?"
                           + (correcta ? ", completado = 1" : "") + " WHERE id_nino = ? AND id_ejercicio = ?";
                try (PreparedStatement ps = cn.prepareStatement(upd)) {
                    ps.setTimestamp(1, t);
                    ps.setInt(2, idNino);
                    ps.setInt(3, e.id);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = cn.prepareStatement("INSERT INTO PROGRESO_EJERCICIO "
                        + "(id_nino, id_ejercicio, completado, intentos, fecha_ultimo) VALUES (?, ?, ?, 1, ?)")) {
                    ps.setInt(1, idNino);
                    ps.setInt(2, e.id);
                    ps.setInt(3, correcta ? 1 : 0);
                    ps.setTimestamp(4, t);
                    ps.executeUpdate();
                }
            }
            return correcta && desbloquear(cn, idNino, e.idPalabra, t);
        }
    }

    /**
     * Repaso desde "Mis palabras": siempre guarda la fila en INTENTO; veces_repasada + 1 solo cuando
     * lo responde bien (un repaso = una vez que acierta). No cambia el avance de niveles.
     */
    public void registrarRepaso(int idNino, Ejercicio e, String respuesta, boolean correcta) throws SQLException {
        Timestamp t = ahora();
        try (Connection cn = conexion()) {
            insertarIntento(cn, idNino, e.id, respuesta, correcta, t);
            if (!correcta) { return; }
            try (PreparedStatement ps = cn.prepareStatement("UPDATE PALABRA_DESBLOQUEADA SET veces_repasada = "
                    + "veces_repasada + 1, fecha_ultimo_repaso = ? WHERE id_nino = ? AND id_palabra = ?")) {
                ps.setTimestamp(1, t);
                ps.setInt(2, idNino);
                ps.setInt(3, e.idPalabra);
                ps.executeUpdate();
            }
        }
    }

    private void insertarIntento(Connection cn, int idNino, int idEjercicio, String respuesta, boolean correcta,
                                 Timestamp t) throws SQLException {
        String r = respuesta == null ? "" : respuesta;
        if (r.length() > 250) { r = r.substring(0, 250); }
        try (PreparedStatement ps = cn.prepareStatement("INSERT INTO INTENTO (id_nino, id_ejercicio, respuesta, "
                + "es_correcta, fecha) VALUES (?, ?, ?, ?, ?)")) {
            ps.setInt(1, idNino);
            ps.setInt(2, idEjercicio);
            ps.setString(3, r);
            ps.setInt(4, correcta ? 1 : 0);
            ps.setTimestamp(5, t);
            ps.executeUpdate();
        }
    }

    private boolean desbloquear(Connection cn, int idNino, int idPalabra, Timestamp t) throws SQLException {
        try (PreparedStatement ps = cn.prepareStatement(
                "SELECT 1 FROM PALABRA_DESBLOQUEADA WHERE id_nino = ? AND id_palabra = ?")) {
            ps.setInt(1, idNino);
            ps.setInt(2, idPalabra);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) { return false; }
            }
        }
        try (PreparedStatement ps = cn.prepareStatement("INSERT INTO PALABRA_DESBLOQUEADA "
                + "(id_nino, id_palabra, fecha_desbloqueo, veces_repasada) VALUES (?, ?, ?, 0)")) {
            ps.setInt(1, idNino);
            ps.setInt(2, idPalabra);
            ps.setTimestamp(3, t);
            ps.executeUpdate();
        }
        return true;
    }

    /**
     * Al completar un nivel por primera vez: suma estrellas en PROGRESO_MODULO y en PERFIL_NINO.estrellas_total,
     * y mueve id_nivel_actual al nivel siguiente (sin pasar del 5).
     */
    public void sumarEstrellas(int idNino, int nivelNumero, int estrellas) throws SQLException {
        Timestamp t = ahora();
        try (Connection cn = conexion()) {
            int idModulo = -1;
            try (PreparedStatement ps = cn.prepareStatement("SELECT id_modulo FROM MODULO WHERE codigo = ?")) {
                ps.setString(1, CODIGO_MODULO);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { idModulo = rs.getInt(1); } }
            }
            int idNivel = -1;
            try (PreparedStatement ps = cn.prepareStatement(
                    "SELECT id_nivel FROM NIVEL WHERE numero = ?")) {
                ps.setInt(1, Math.min(nivelNumero + 1, 5));
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { idNivel = rs.getInt(1); } }
            }
            if (idModulo > 0 && idNivel > 0) {
                int nivelGuardado = -1;
                try (PreparedStatement ps = cn.prepareStatement("SELECT n.numero FROM PROGRESO_MODULO pm "
                        + "JOIN NIVEL n ON n.id_nivel = pm.id_nivel_actual WHERE pm.id_nino = ? AND pm.id_modulo = ?")) {
                    ps.setInt(1, idNino);
                    ps.setInt(2, idModulo);
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { nivelGuardado = rs.getInt(1); } }
                }
                if (nivelGuardado < 0) {
                    try (PreparedStatement ps = cn.prepareStatement("INSERT INTO PROGRESO_MODULO (id_nino, id_modulo, "
                            + "id_nivel_actual, id_contenido_actual, estrellas, ultima_actividad) VALUES (?, ?, ?, NULL, ?, ?)")) {
                        ps.setInt(1, idNino);
                        ps.setInt(2, idModulo);
                        ps.setInt(3, idNivel);
                        ps.setInt(4, estrellas);
                        ps.setTimestamp(5, t);
                        ps.executeUpdate();
                    }
                } else {
                    boolean subeNivel = Math.min(nivelNumero + 1, 5) > nivelGuardado;
                    String upd = "UPDATE PROGRESO_MODULO SET estrellas = estrellas + ?, ultima_actividad = ?"
                               + (subeNivel ? ", id_nivel_actual = ?" : "") + " WHERE id_nino = ? AND id_modulo = ?";
                    try (PreparedStatement ps = cn.prepareStatement(upd)) {
                        int i = 1;
                        ps.setInt(i++, estrellas);
                        ps.setTimestamp(i++, t);
                        if (subeNivel) { ps.setInt(i++, idNivel); }
                        ps.setInt(i++, idNino);
                        ps.setInt(i, idModulo);
                        ps.executeUpdate();
                    }
                }
            }
            try (PreparedStatement ps = cn.prepareStatement(
                    "UPDATE PERFIL_NINO SET estrellas_total = estrellas_total + ? WHERE id_nino = ?")) {
                ps.setInt(1, estrellas);
                ps.setInt(2, idNino);
                ps.executeUpdate();
            }
        }
    }

    // ------------------------------------------------------------------ pruebas
    /** Borra el avance de Aprende palabras de un niño (para volver a probar desde el nivel 1). */
    public int reiniciar(int idNino) throws SQLException {
        String sub = "SELECT e.id_ejercicio FROM EJERCICIO e JOIN CONTENIDO c ON c.id_contenido = e.id_contenido "
                   + "WHERE c.tipo_contenido = 'PALABRA'";
        int n = 0;
        try (Connection cn = conexion()) {
            String[] sqls = {
                "DELETE FROM INTENTO WHERE id_nino = ? AND id_ejercicio IN (" + sub + ")",
                "DELETE FROM PROGRESO_EJERCICIO WHERE id_nino = ? AND id_ejercicio IN (" + sub + ")",
                "DELETE FROM PALABRA_DESBLOQUEADA WHERE id_nino = ?",
                "DELETE FROM PROGRESO_MODULO WHERE id_nino = ? AND id_modulo IN (SELECT id_modulo FROM MODULO WHERE codigo = '"
                        + CODIGO_MODULO + "')"
            };
            for (String s : sqls) {
                try (PreparedStatement ps = cn.prepareStatement(s)) {
                    ps.setInt(1, idNino);
                    n += ps.executeUpdate();
                }
            }
        }
        return n;
    }
}
