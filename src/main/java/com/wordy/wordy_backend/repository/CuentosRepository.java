package com.wordy.wordy_backend.repository;

import com.wordy.wordy_backend.model.Cuento;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * CuentosRepository.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/repository/CuentosRepository.java
 *
 * Acceso a Azure SQL (WordyDB) para Cuenta cuentos, con JDBC puro sobre el DataSource que Spring ya configura
 * con application.properties (no necesita dependencias nuevas). SQL estándar: sin TOP, MERGE ni GETDATE;
 * las fechas viajan como Timestamp (parámetros), así que el código es sencillo de leer.
 *
 * TABLAS QUE LEE:   CUENTO, CUENTO_ESCENA, HUECO_CUENTO, OPCION_HUECO,
 *                   PREGUNTA_CUENTO, OPCION_PREGUNTA
 * TABLA QUE ESCRIBE: PROGRESO_CUENTO  (una fila por niño y cuento)
 *
 * PROGRESO_CUENTO:  estado EN_CURSO al abrir el cuento, COMPLETADO al terminar la trivia.
 *   aciertos_huecos   = huecos acertados al primer intento
 *   errores_huecos    = toques de más (max(0, toques - huecos))
 *   aciertos_preguntas / errores_preguntas = trivia final
 *   estrellas_ganadas = la mejor de todas las veces que lo repita (1 a 3)
 *   fecha_inicio se conserva; fecha_fin se actualiza al terminar.
 */
@Repository
public class CuentosRepository {

    private static final Logger LOG = Logger.getLogger(CuentosRepository.class.getName());

    private final DataSource dataSource;
    private final String sqlNino;

    /**
     * sqlNino: consulta que convierte USUARIO.id_usuario (lo que devuelve /api/login) en
     * PERFIL_NINO.id_nino (lo que usa PROGRESO_CUENTO). Se puede cambiar SIN tocar código
     * agregando en application.properties:
     *   wordy.cuentos.sql-nino=SELECT id_nino FROM PERFIL_NINO WHERE id_usuario = ?
     */
    public CuentosRepository(DataSource dataSource,
            @Value("${wordy.cuentos.sql-nino:SELECT id_nino FROM PERFIL_NINO WHERE id_usuario = ?}") String sqlNino) {
        this.dataSource = dataSource;
        this.sqlNino = sqlNino;
    }

    private Connection conexion() throws SQLException {
        return dataSource.getConnection();
    }

    /** id_nino del usuario que inició sesión (o null si su cuenta no tiene perfil de niño). */
    public Integer resolverNino(int idUsuario) {
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sqlNino)) {
            ps.setInt(1, idUsuario);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) { return Integer.valueOf(rs.getInt(1)); }
            }
            return null;
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "No se pudo resolver el niño con la consulta configurada (revisa wordy.cuentos.sql-nino): " + e.getMessage());
        }
        // Respaldo: si la consulta no sirve, se prueba suponiendo id_nino = id_usuario.
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement("SELECT id_nino FROM PERFIL_NINO WHERE id_nino = ?")) {
            ps.setInt(1, idUsuario);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) { return Integer.valueOf(rs.getInt(1)); }
            }
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "Tampoco funcionó el respaldo de PERFIL_NINO: " + e.getMessage());
        }
        return null;
    }


    public static final String EN_CURSO   = "EN_CURSO";
    public static final String COMPLETADO = "COMPLETADO";

    // ------------------------------------------------------------------ clases de resultado
    public static class Resumen {
        public int id, nivel;
        public String titulo;
    }

    public static class ResultadoHueco {
        public boolean existe;
        public boolean correcta;
        public String palabraCorrecta;
    }

    /** Una fila para la pantalla de Control Parental. */
    public static class ResultadoFila {
        public int idNino, idCuento, nivel;
        public String titulo, estado;
        public int aciertosHuecos, erroresHuecos, aciertosPreguntas, erroresPreguntas, estrellas;
        public Timestamp fechaInicio, fechaFin;

        public int totalPreguntas() { return aciertosPreguntas + erroresPreguntas; }
        public int porcentajeTrivia() {
            int t = totalPreguntas();
            return t == 0 ? 0 : Math.round(100f * aciertosPreguntas / t);
        }
    }

    // ------------------------------------------------------------------ catálogo
    /** Cuentos que existen en la BD, por nivel (si hay dos con el mismo nivel gana el de menor id). */
    public Map<Integer, Resumen> nivelesPublicados() throws SQLException {
        Map<Integer, Resumen> m = new LinkedHashMap<Integer, Resumen>();
        String sql = "SELECT id_cuento, sinopsis, nivel FROM CUENTO ORDER BY nivel, id_cuento";
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                int nivel = rs.getInt("nivel");
                if (m.containsKey(nivel)) { continue; }
                Resumen r = new Resumen();
                r.id = rs.getInt("id_cuento");
                r.nivel = nivel;
                r.titulo = Cuento.tituloDe(rs.getString("sinopsis"), nivel);
                m.put(nivel, r);
            }
        }
        return m;
    }

    /** Niveles que el niño ya completó. */
    public Set<Integer> nivelesCompletados(int idNino) throws SQLException {
        Set<Integer> s = new HashSet<Integer>();
        String sql = "SELECT c.nivel FROM PROGRESO_CUENTO p JOIN CUENTO c ON c.id_cuento = p.id_cuento "
                   + "WHERE p.id_nino = ? AND p.estado = ?";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            ps.setString(2, COMPLETADO);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) { s.add(rs.getInt(1)); }
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ contenido de un cuento
    public Cuento obtenerPorNivel(int nivel) throws SQLException {
        String sql = "SELECT id_cuento FROM CUENTO WHERE nivel = ? ORDER BY id_cuento";
        int id = -1;
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, nivel);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) { id = rs.getInt(1); }
            }
        }
        return id < 0 ? null : obtenerPorId(id);
    }

    public Cuento obtenerPorId(int idCuento) throws SQLException {
        try (Connection cn = conexion()) {
            Cuento c = null;
            String sql = "SELECT id_cuento, sinopsis, url_portada, url_audio, nivel FROM CUENTO WHERE id_cuento = ?";
            try (PreparedStatement ps = cn.prepareStatement(sql)) {
                ps.setInt(1, idCuento);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        c = new Cuento();
                        c.id = rs.getInt("id_cuento");
                        c.nivel = rs.getInt("nivel");
                        c.sinopsis = rs.getString("sinopsis");
                        c.titulo = Cuento.tituloDe(c.sinopsis, c.nivel);
                        c.descripcion = Cuento.descripcionDe(c.sinopsis);
                        c.urlPortada = rs.getString("url_portada");
                        c.urlAudio = rs.getString("url_audio");
                    }
                }
            }
            if (c == null) { return null; }
            cargarContenido(cn, c);
            return c;
        }
    }

    private static Double decimal(ResultSet rs, String col) throws SQLException {
        BigDecimal b = rs.getBigDecimal(col);
        return b == null ? null : Double.valueOf(b.doubleValue());
    }

    /** 5 consultas (escenas, huecos, opciones de huecos, preguntas, opciones de preguntas). */
    private void cargarContenido(Connection cn, Cuento c) throws SQLException {
        Map<Integer, Cuento.Escena> escenas = new HashMap<Integer, Cuento.Escena>();
        Map<Integer, Cuento.Hueco> huecos = new HashMap<Integer, Cuento.Hueco>();
        Map<Integer, Cuento.Pregunta> preguntas = new HashMap<Integer, Cuento.Pregunta>();

        String sqlE = "SELECT id_escena, orden, texto, url_ilustracion, url_audio, audio_inicio_seg, audio_fin_seg "
                    + "FROM CUENTO_ESCENA WHERE id_cuento = ? ORDER BY orden, id_escena";
        try (PreparedStatement ps = cn.prepareStatement(sqlE)) {
            ps.setInt(1, c.id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cuento.Escena e = new Cuento.Escena(rs.getInt("id_escena"), rs.getInt("orden"),
                            rs.getString("texto"), rs.getString("url_ilustracion"), rs.getString("url_audio"),
                            decimal(rs, "audio_inicio_seg"), decimal(rs, "audio_fin_seg"));
                    c.escenas.add(e);
                    escenas.put(e.id, e);
                }
            }
        }

        String sqlH = "SELECT h.id_hueco, h.id_escena, h.orden, h.texto_antes, h.texto_despues "
                    + "FROM HUECO_CUENTO h JOIN CUENTO_ESCENA e ON e.id_escena = h.id_escena "
                    + "WHERE e.id_cuento = ? ORDER BY h.id_escena, h.orden, h.id_hueco";
        try (PreparedStatement ps = cn.prepareStatement(sqlH)) {
            ps.setInt(1, c.id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cuento.Hueco h = new Cuento.Hueco(rs.getInt("id_hueco"), rs.getInt("orden"),
                            rs.getString("texto_antes"), rs.getString("texto_despues"));
                    Cuento.Escena e = escenas.get(rs.getInt("id_escena"));
                    if (e != null) { e.huecos.add(h); huecos.put(h.id, h); }
                }
            }
        }

        String sqlOH = "SELECT o.id_opcion, o.id_hueco, o.palabra, o.es_correcta "
                     + "FROM OPCION_HUECO o JOIN HUECO_CUENTO h ON h.id_hueco = o.id_hueco "
                     + "JOIN CUENTO_ESCENA e ON e.id_escena = h.id_escena "
                     + "WHERE e.id_cuento = ? ORDER BY o.id_opcion";
        try (PreparedStatement ps = cn.prepareStatement(sqlOH)) {
            ps.setInt(1, c.id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cuento.Hueco h = huecos.get(rs.getInt("id_hueco"));
                    if (h != null) {
                        h.opciones.add(new Cuento.Opcion(rs.getInt("id_opcion"), rs.getString("palabra"),
                                rs.getInt("es_correcta") == 1));
                    }
                }
            }
        }

        String sqlP = "SELECT id_pregunta, orden, enunciado FROM PREGUNTA_CUENTO "
                    + "WHERE id_cuento = ? ORDER BY orden, id_pregunta";
        try (PreparedStatement ps = cn.prepareStatement(sqlP)) {
            ps.setInt(1, c.id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cuento.Pregunta p = new Cuento.Pregunta(rs.getInt("id_pregunta"), rs.getInt("orden"),
                            rs.getString("enunciado"));
                    c.preguntas.add(p);
                    preguntas.put(p.id, p);
                }
            }
        }

        // Se ordena por id_opcion: así se conserva el orden a), b), c) con el que se insertaron.
        String sqlOP = "SELECT o.id_opcion, o.id_pregunta, o.texto, o.es_correcta "
                     + "FROM OPCION_PREGUNTA o JOIN PREGUNTA_CUENTO p ON p.id_pregunta = o.id_pregunta "
                     + "WHERE p.id_cuento = ? ORDER BY o.id_opcion";
        try (PreparedStatement ps = cn.prepareStatement(sqlOP)) {
            ps.setInt(1, c.id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cuento.Pregunta p = preguntas.get(rs.getInt("id_pregunta"));
                    if (p != null) {
                        p.opciones.add(new Cuento.Opcion(rs.getInt("id_opcion"), rs.getString("texto"),
                                rs.getInt("es_correcta") == 1));
                    }
                }
            }
        }
        c.depurar();
    }

    // ------------------------------------------------------------------ validar un hueco (AJAX)
    /** Revisa la palabra elegida (sin importar mayúsculas ni espacios; las tildes sí cuentan). */
    public ResultadoHueco validarHueco(int idHueco, String palabra) throws SQLException {
        ResultadoHueco r = new ResultadoHueco();
        String sql = "SELECT palabra, es_correcta FROM OPCION_HUECO WHERE id_hueco = ?";
        String elegida = palabra == null ? "" : palabra.trim();
        boolean hayOpciones = false;
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idHueco);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    hayOpciones = true;
                    String p = rs.getString("palabra");
                    boolean esOk = rs.getInt("es_correcta") == 1;
                    if (esOk) { r.palabraCorrecta = p; }
                    if (esOk && p != null && p.trim().equalsIgnoreCase(elegida)) { r.correcta = true; }
                }
            }
        }
        r.existe = hayOpciones && r.palabraCorrecta != null;
        return r;
    }

    // ------------------------------------------------------------------ progreso
    /** Al abrir un cuento: crea la fila EN_CURSO si el niño aún no tiene una (no pisa un COMPLETADO). */
    public boolean iniciarProgreso(int idNino, int idCuento) throws SQLException {
        try (Connection cn = conexion()) {
            if (existeProgreso(cn, idNino, idCuento)) { return false; }
            insertarProgreso(cn, idNino, idCuento, EN_CURSO, 0, 0, 0, 0, 0, null);
            return true;
        }
    }

    private boolean existeProgreso(Connection cn, int idNino, int idCuento) throws SQLException {
        String sql = "SELECT 1 FROM PROGRESO_CUENTO WHERE id_nino = ? AND id_cuento = ?";
        try (PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            ps.setInt(2, idCuento);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    private void insertarProgreso(Connection cn, int idNino, int idCuento, String estado,
                                  int aH, int eH, int aP, int eP, int estrellas, Timestamp fin) throws SQLException {
        String sql = "INSERT INTO PROGRESO_CUENTO (id_nino, id_cuento, estado, id_escena_actual, aciertos_huecos, "
                   + "errores_huecos, aciertos_preguntas, errores_preguntas, estrellas_ganadas, fecha_inicio, fecha_fin) "
                   + "VALUES (?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            ps.setInt(2, idCuento);
            ps.setString(3, estado);
            ps.setInt(4, aH);
            ps.setInt(5, eH);
            ps.setInt(6, aP);
            ps.setInt(7, eP);
            ps.setInt(8, estrellas);
            ps.setTimestamp(9, new Timestamp(System.currentTimeMillis()));
            if (fin == null) { ps.setNull(10, Types.TIMESTAMP); } else { ps.setTimestamp(10, fin); }
            ps.executeUpdate();
        }
    }

    /** Al terminar la trivia: marca COMPLETADO y guarda contadores. Conserva la mejor puntuación. */
    public void guardarFinal(int idNino, int idCuento, int aciertosHuecos, int erroresHuecos,
                             int aciertosPreguntas, int erroresPreguntas, int estrellas) throws SQLException {
        Timestamp ahora = new Timestamp(System.currentTimeMillis());
        try (Connection cn = conexion()) {
            int previas = -1;
            String sel = "SELECT estrellas_ganadas FROM PROGRESO_CUENTO WHERE id_nino = ? AND id_cuento = ?";
            try (PreparedStatement ps = cn.prepareStatement(sel)) {
                ps.setInt(1, idNino);
                ps.setInt(2, idCuento);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { previas = rs.getInt(1); }
                }
            }
            if (previas < 0) {
                insertarProgreso(cn, idNino, idCuento, COMPLETADO, aciertosHuecos, erroresHuecos,
                        aciertosPreguntas, erroresPreguntas, estrellas, ahora);
                return;
            }
            String upd = "UPDATE PROGRESO_CUENTO SET estado = ?, aciertos_huecos = ?, errores_huecos = ?, "
                       + "aciertos_preguntas = ?, errores_preguntas = ?, estrellas_ganadas = ?, fecha_fin = ? "
                       + "WHERE id_nino = ? AND id_cuento = ?";
            try (PreparedStatement ps = cn.prepareStatement(upd)) {
                ps.setString(1, COMPLETADO);
                ps.setInt(2, aciertosHuecos);
                ps.setInt(3, erroresHuecos);
                ps.setInt(4, aciertosPreguntas);
                ps.setInt(5, erroresPreguntas);
                ps.setInt(6, Math.max(previas, estrellas));
                ps.setTimestamp(7, ahora);
                ps.setInt(8, idNino);
                ps.setInt(9, idCuento);
                ps.executeUpdate();
            }
        }
    }

    // ------------------------------------------------------------------ Control Parental
    /** Historial del niño (una fila por cuento), del nivel 1 al 5. */
    public List<ResultadoFila> obtenerHistorialParental(int idNino) throws SQLException {
        List<ResultadoFila> lista = new ArrayList<ResultadoFila>();
        String sql = "SELECT p.id_nino, p.id_cuento, c.sinopsis, c.nivel, p.estado, p.aciertos_huecos, p.errores_huecos, "
                   + "p.aciertos_preguntas, p.errores_preguntas, p.estrellas_ganadas, p.fecha_inicio, p.fecha_fin "
                   + "FROM PROGRESO_CUENTO p JOIN CUENTO c ON c.id_cuento = p.id_cuento "
                   + "WHERE p.id_nino = ? ORDER BY c.nivel";
        try (Connection cn = conexion(); PreparedStatement ps = cn.prepareStatement(sql)) {
            ps.setInt(1, idNino);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ResultadoFila f = new ResultadoFila();
                    f.idNino = rs.getInt("id_nino");
                    f.idCuento = rs.getInt("id_cuento");
                    f.nivel = rs.getInt("nivel");
                    f.titulo = Cuento.tituloDe(rs.getString("sinopsis"), f.nivel);
                    f.estado = rs.getString("estado");
                    f.aciertosHuecos = rs.getInt("aciertos_huecos");
                    f.erroresHuecos = rs.getInt("errores_huecos");
                    f.aciertosPreguntas = rs.getInt("aciertos_preguntas");
                    f.erroresPreguntas = rs.getInt("errores_preguntas");
                    f.estrellas = rs.getInt("estrellas_ganadas");
                    f.fechaInicio = rs.getTimestamp("fecha_inicio");
                    f.fechaFin = rs.getTimestamp("fecha_fin");
                    lista.add(f);
                }
            }
        }
        return lista;
    }

    // ------------------------------------------------------------------ pruebas
    /** Borra el progreso de Cuenta cuentos de un niño (para volver a probar desde el nivel 1). */
    public int reiniciarProgreso(int idNino) throws SQLException {
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement("DELETE FROM PROGRESO_CUENTO WHERE id_nino = ?")) {
            ps.setInt(1, idNino);
            return ps.executeUpdate();
        }
    }

    public int reiniciarCuento(int idNino, int idCuento) throws SQLException {
        try (Connection cn = conexion();
             PreparedStatement ps = cn.prepareStatement("DELETE FROM PROGRESO_CUENTO WHERE id_nino = ? AND id_cuento = ?")) {
            ps.setInt(1, idNino);
            ps.setInt(2, idCuento);
            return ps.executeUpdate();
        }
    }
}
