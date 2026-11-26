package com.wordy.wordy_backend.service;

import com.wordy.wordy_backend.model.Cuento;
import com.wordy.wordy_backend.repository.CuentosRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * CuentosService.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/service/CuentosService.java
 *
 * Aquí vive la lógica del módulo (lo que antes hacía el controlador de cuentos.jsp):
 *   mapa      -> estado de cada nivel (bloqueado / disponible / completado)
 *   abrir     -> entrega el cuento SIN respuestas, crea el progreso EN_CURSO y un "ticket"
 *   validar   -> revisa UNA palabra elegida en un hueco
 *   finalizar -> califica la trivia y guarda en PROGRESO_CUENTO (solo si el ticket es válido)
 *   historial -> lo que lee Control Parental
 */
@Service
public class CuentosService {

    private static final long VIGENCIA_TICKET_MS = 6L * 60 * 60 * 1000;   // 6 horas

    private static class Ticket {
        final int idNino, idCuento;
        final long expira;
        Ticket(int idNino, int idCuento) {
            this.idNino = idNino;
            this.idCuento = idCuento;
            this.expira = System.currentTimeMillis() + VIGENCIA_TICKET_MS;
        }
    }

    /** Tickets de un solo uso (evitan guardar dos veces si recargan la página de resultado). En memoria. */
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<String, Ticket>();
    private final CuentosRepository repo;

    public CuentosService(CuentosRepository repo) {
        this.repo = repo;
    }

    // ------------------------------------------------------------------ utilidades
    private static int idPositivo(Object o, String que) {
        int v = entero(o, -1);
        if (v <= 0) { throw new CuentosException(400, "Falta " + que + "."); }
        return v;
    }

    /** Convierte a entero (acepta Integer, Long, "12"…). Si no es número devuelve defecto. */
    static int entero(Object o, int defecto) {
        if (o instanceof Number) { return ((Number) o).intValue(); }
        if (o instanceof String) {
            try { return Integer.parseInt(((String) o).trim()); } catch (NumberFormatException e) { return defecto; }
        }
        return defecto;
    }

    private static int limitar(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    private void limpiarTickets() {
        if (tickets.size() < 500) { return; }
        long ahora = System.currentTimeMillis();
        for (Map.Entry<String, Ticket> e : tickets.entrySet()) {
            if (e.getValue().expira < ahora) { tickets.remove(e.getKey()); }
        }
    }

    // ------------------------------------------------------------------ MAPA
    public Map<String, Object> mapa(Object idUsuarioParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        Map<Integer, CuentosRepository.Resumen> res = repo.nivelesPublicados();
        Set<Integer> completados = nino == null ? new java.util.HashSet<Integer>() : repo.nivelesCompletados(nino.intValue());

        List<Object> niveles = new ArrayList<Object>();
        boolean hayContenido = false;
        for (int n = 1; n <= Cuento.TOTAL_NIVELES; n++) {
            String estado;
            CuentosRepository.Resumen r = res.get(n);
            if (r == null)                                    { estado = "bloqueado"; }
            else if (completados.contains(n))                 { estado = "completado"; hayContenido = true; }
            else if (n == 1 || completados.contains(n - 1))   { estado = "disponible"; hayContenido = true; }
            else                                              { estado = "bloqueado"; hayContenido = true; }
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("nivel", n);
            m.put("titulo", r != null ? r.titulo : "Nivel " + n);
            m.put("estado", estado);
            niveles.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", true);
        out.put("hayContenido", hayContenido);
        out.put("perfilNino", nino != null);
        out.put("niveles", niveles);
        return out;
    }

    // ------------------------------------------------------------------ ABRIR UN CUENTO
    public Map<String, Object> abrir(Object idUsuarioParam, int nivel) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Cuento c = repo.obtenerPorNivel(nivel);
        if (c == null) { throw new CuentosException(404, "No hay contenido disponible para este nivel."); }
        if (c.escenas.isEmpty() || c.preguntas.isEmpty()) {
            throw new CuentosException(409, "Este cuento todavía no está completo.");
        }
        Integer nino = repo.resolverNino(idUsuario);
        if (nivel > 1 && (nino == null || !repo.nivelesCompletados(nino.intValue()).contains(nivel - 1))) {
            throw new CuentosException(403, "Primero completa el cuento anterior para desbloquear este.");
        }

        String aviso = null;
        String ticket = null;
        if (nino == null) {
            aviso = "Puedes leer el cuento, pero tu cuenta aún no tiene perfil de niño y no se guardará tu avance.";
        } else {
            try {
                repo.iniciarProgreso(nino.intValue(), c.id);          // EN_CURSO (no pisa un COMPLETADO)
                limpiarTickets();
                ticket = UUID.randomUUID().toString();
                tickets.put(ticket, new Ticket(nino.intValue(), c.id));
            } catch (Exception e) {
                aviso = "Puedes leer el cuento, pero no pudimos registrar tu avance.";
            }
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", true);
        out.put("cuento", c.aMapaCliente());
        out.put("preguntas", c.preguntasCliente());
        out.put("ticket", ticket);
        out.put("aviso", aviso);
        return out;
    }

    // ------------------------------------------------------------------ VALIDAR UN HUECO
    public Map<String, Object> validar(Map<String, Object> cuerpo) throws Exception {
        int idHueco = entero(cuerpo == null ? null : cuerpo.get("idHueco"), -1);
        Object resp = cuerpo == null ? null : cuerpo.get("respuesta");
        if (idHueco <= 0 || !(resp instanceof String)) {
            throw new CuentosException(400, "Datos incompletos");
        }
        CuentosRepository.ResultadoHueco rh = repo.validarHueco(idHueco, (String) resp);
        if (!rh.existe) { throw new CuentosException(400, "Datos incompletos"); }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (rh.correcta) {
            out.put("ok", true);
            out.put("palabra", rh.palabraCorrecta);
        } else {
            out.put("ok", false);
        }
        return out;
    }

    // ------------------------------------------------------------------ FINALIZAR (trivia + guardar)
    public Map<String, Object> finalizar(Map<String, Object> cuerpo) throws Exception {
        if (cuerpo == null) { throw new CuentosException(400, "Datos incompletos."); }
        int idUsuario = idPositivo(cuerpo.get("idUsuario"), "el usuario");
        int idCuento = idPositivo(cuerpo.get("idCuento"), "el cuento");
        Cuento c = repo.obtenerPorId(idCuento);
        if (c == null || c.escenas.isEmpty() || c.preguntas.isEmpty()) {
            throw new CuentosException(404, "No hay contenido disponible para este cuento.");
        }

        // 1) Cada pregunta debe traer una opción que SÍ pertenezca a ella.
        Object r = cuerpo.get("respuestas");
        if (!(r instanceof Map)) { throw new CuentosException(400, "Completa la actividad antes de enviar."); }
        Map<?, ?> respuestas = (Map<?, ?>) r;
        int total = c.preguntas.size();
        Cuento.Opcion[] elegidas = new Cuento.Opcion[total];
        for (int i = 0; i < total; i++) {
            Cuento.Pregunta q = c.preguntas.get(i);
            Cuento.Opcion o = q.opcionPorId(entero(respuestas.get(String.valueOf(q.id)), -1));
            if (o == null) { throw new CuentosException(400, "Completa la actividad antes de enviar."); }
            elegidas[i] = o;
        }

        // 2) Calificar.
        int aciertos = 0;
        List<Object> detalle = new ArrayList<Object>();
        for (int i = 0; i < total; i++) {
            Cuento.Pregunta q = c.preguntas.get(i);
            boolean ok = elegidas[i].correcta;
            if (ok) { aciertos++; }
            Map<String, Object> d = new LinkedHashMap<String, Object>();
            d.put("enunciado", q.enunciado);
            d.put("elegida", elegidas[i].texto);
            d.put("correcta", q.correcta().texto);
            d.put("acerto", ok);
            detalle.add(d);
        }
        int estrellas = (aciertos == total) ? 3 : (aciertos * 2 >= total ? 2 : 1);

        // 3) Guardar en PROGRESO_CUENTO (solo con ticket válido de ESTE niño y ESTE cuento).
        int huecosTotal = c.totalHuecos();
        int huecosOk = Math.min(limitar(entero(cuerpo.get("hAciertos"), 0), 0, 50), huecosTotal);
        int toques = limitar(entero(cuerpo.get("hIntentos"), 0), 0, 500);
        int erroresHuecos = Math.max(0, toques - huecosTotal);

        boolean guardado = false;
        String mensaje;
        Integer nino = repo.resolverNino(idUsuario);
        String t = cuerpo.get("ticket") instanceof String ? (String) cuerpo.get("ticket") : "";
        Ticket tk = t.isEmpty() ? null : tickets.get(t);
        if (nino == null) {
            mensaje = "Terminaste el cuento, pero tu cuenta aún no tiene perfil de niño y no se guardó tu avance.";
        } else if (tk == null || tk.expira < System.currentTimeMillis()
                || tk.idNino != nino.intValue() || tk.idCuento != c.id || tickets.remove(t) == null) {
            mensaje = "Este resultado ya se había guardado.";
        } else {
            try {
                repo.guardarFinal(nino.intValue(), c.id, huecosOk, erroresHuecos, aciertos, total - aciertos, estrellas);
                guardado = true;
                mensaje = "Tu avance quedó guardado. ¡Tu tutor podrá verlo en Control Parental!";
            } catch (Exception e) {
                mensaje = "Terminaste el cuento, pero no pudimos guardar tu avance.";
            }
        }

        Integer siguiente = null;
        if (c.nivel < Cuento.TOTAL_NIVELES && repo.nivelesPublicados().containsKey(c.nivel + 1)) {
            siguiente = Integer.valueOf(c.nivel + 1);
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", true);
        out.put("aciertos", aciertos);
        out.put("total", total);
        out.put("estrellas", estrellas);
        out.put("guardado", guardado);
        out.put("mensaje", mensaje);
        out.put("nivel", c.nivel);
        out.put("tituloNivel", c.tituloNivel());
        out.put("siguienteNivel", siguiente);
        out.put("detalle", detalle);
        return out;
    }

    // ------------------------------------------------------------------ CONTROL PARENTAL
    /** Una fila por cuento del niño (del nivel 1 al 5). idUsuario = el de /api/login. */
    public Map<String, Object> historial(Object idUsuarioParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        List<Object> filas = new ArrayList<Object>();
        if (nino != null) {
            for (CuentosRepository.ResultadoFila f : repo.obtenerHistorialParental(nino.intValue())) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("nivel", f.nivel);
                m.put("titulo", f.titulo);
                m.put("estado", f.estado);
                m.put("aciertosHuecos", f.aciertosHuecos);
                m.put("erroresHuecos", f.erroresHuecos);
                m.put("aciertosPreguntas", f.aciertosPreguntas);
                m.put("erroresPreguntas", f.erroresPreguntas);
                m.put("porcentajeTrivia", f.porcentajeTrivia());
                m.put("estrellas", f.estrellas);
                m.put("fechaInicio", f.fechaInicio == null ? null : f.fechaInicio.toString());
                m.put("fechaFin", f.fechaFin == null ? null : f.fechaFin.toString());
                filas.add(m);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", true);
        out.put("perfilNino", nino != null);
        out.put("filas", filas);
        return out;
    }

    // ------------------------------------------------------------------ GUION DE AUDIOS (solo desarrollo)
    public String guion() throws Exception {
        String puntuacion = ".,;:!?”»)…";
        StringBuilder sb = new StringBuilder();
        sb.append("GUION DE AUDIOS - Cuenta cuentos\n");
        sb.append("Graba un archivo por escena y guárdalo en public_html con EXACTAMENTE el nombre indicado.\n");
        sb.append("Desde la 2.ª escena, el audio empieza diciendo la palabra correcta del hueco anterior (ya viene incluida).\n\n");
        for (Map.Entry<Integer, CuentosRepository.Resumen> en : repo.nivelesPublicados().entrySet()) {
            Cuento c = repo.obtenerPorId(en.getValue().id);
            if (c == null) { continue; }
            sb.append("==== ").append(c.tituloNivel()).append(" (").append(c.escenas.size()).append(" audios) ====\n");
            for (int i = 0; i < c.escenas.size(); i++) {
                Cuento.Escena e = c.escenas.get(i);
                String previa = (i > 0 && c.escenas.get(i - 1).hueco() != null) ? c.escenas.get(i - 1).hueco().correcta().texto : "";
                String t = e.texto;
                boolean puntua = !t.isEmpty() && puntuacion.indexOf(t.charAt(0)) >= 0;
                String leer = previa.isEmpty() ? t : previa + (puntua ? "" : " ") + t;
                String archivo = (e.audio != null && !e.audio.trim().isEmpty()) ? e.audio
                        : (e.tieneTramo() ? c.urlAudio + " (de " + e.inicio + " s a " + e.fin + " s)" : "(sin audio: usará la voz del navegador)");
                sb.append("\n[").append(e.orden).append("] ").append(archivo).append('\n');
                sb.append("    ").append(leer).append('\n');
                if (e.hueco() != null) { sb.append("    -> se detiene en el hueco (correcta: ").append(e.hueco().correcta().texto).append(")\n"); }
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
