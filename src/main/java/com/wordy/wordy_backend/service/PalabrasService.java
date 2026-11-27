package com.wordy.wordy_backend.service;

import com.wordy.wordy_backend.repository.PalabrasRepository;
import com.wordy.wordy_backend.repository.PalabrasRepository.Desbloqueo;
import com.wordy.wordy_backend.repository.PalabrasRepository.Ejercicio;
import com.wordy.wordy_backend.repository.PalabrasRepository.Opcion;
import com.wordy.wordy_backend.repository.PalabrasRepository.Palabra;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PalabrasService.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/service/PalabrasService.java
 *
 * Lógica del módulo APRENDE PALABRAS (casos de uso 7, 8 y 9):
 *   mapa        -> estado de los 5 niveles por actividad (bloqueado / disponible / completado)
 *   jugar       -> ejercicios de un nivel SIN respuestas (opciones revueltas) + ticket
 *   validar     -> revisa UNA respuesta, guarda INTENTO / PROGRESO_EJERCICIO y desbloquea la palabra
 *   finalizar   -> estrellas del nivel (solo se suman la primera vez que se completa)
 *   misPalabras -> "Diccionario del gusanito": solo muestra el contenido de lo desbloqueado
 *   repaso      -> pregunta de 4 opciones de una palabra ya desbloqueada
 *   progreso    -> resumen para Control Parental
 *
 * Actividades:
 *   "practica" = Ejercicios prácticos (SILABAS + SELECCION_MULTIPLE de cada palabra)
 *   "imagenes" = Relacionar con imágenes (IMAGEN_PALABRA)
 * Un nivel está COMPLETADO cuando el niño terminó cualquiera de sus dos actividades;
 * el nivel siguiente se desbloquea al completar el anterior.
 */
@Service
public class PalabrasService {

    public static final int TOTAL_NIVELES = 5;
    public static final String PRACTICA = "practica";
    public static final String IMAGENES = "imagenes";
    private static final long VIGENCIA_TICKET_MS = 6L * 60 * 60 * 1000;

    /** Emoji de respaldo cuando la palabra todavía no tiene imagen en la BD (url_imagen NULL). */
    private static final Map<String, String> EMOJI = new HashMap<String, String>();
    static {
        String[][] e = {
            {"ballena", "🐋"}, {"caballo", "🐴"}, {"gallina", "🐔"}, {"jirafa", "🦒"}, {"pollito", "🐤"},
            {"vaca", "🐄"}, {"cebolla", "🧅"}, {"hueso", "🦴"}, {"jabón", "🧼"}, {"lluvia", "🌧️"},
            {"ventana", "🪟"}, {"zapato", "👟"}, {"abeja", "🐝"}, {"bruja", "🧙‍♀️"}, {"cigüeña", "🪺"},
            {"gigante", "🧌"}, {"girasol", "🌻"}, {"llave", "🔑"}, {"búho", "🦉"}, {"hermano", "👦"},
            {"hielo", "🧊"}, {"hormiga", "🐜"}, {"huevo", "🥚"}, {"jabalí", "🐗"}, {"ajeno", "🙅"},
            {"baya", "🫐"}, {"fenicio", "⛵"}, {"gazapo", "🐰"}, {"haber", "📦"}, {"pueril", "🧸"}
        };
        for (String[] par : e) { EMOJI.put(par[0], par[1]); }
    }

    private static class Ticket {
        final int idNino, nivel;
        final String actividad;
        final boolean yaCompletado;
        final long expira;
        Ticket(int idNino, int nivel, String actividad, boolean yaCompletado) {
            this.idNino = idNino;
            this.nivel = nivel;
            this.actividad = actividad;
            this.yaCompletado = yaCompletado;
            this.expira = System.currentTimeMillis() + VIGENCIA_TICKET_MS;
        }
    }

    private final Map<String, Ticket> tickets = new ConcurrentHashMap<String, Ticket>();
    private final PalabrasRepository repo;

    public PalabrasService(PalabrasRepository repo) {
        this.repo = repo;
    }

    // ------------------------------------------------------------------ utilidades
    static int entero(Object o, int defecto) {
        if (o instanceof Number) { return ((Number) o).intValue(); }
        if (o instanceof String) {
            try { return Integer.parseInt(((String) o).trim()); } catch (NumberFormatException e) { return defecto; }
        }
        return defecto;
    }

    private static int idPositivo(Object o, String que) {
        int v = entero(o, -1);
        if (v <= 0) { throw new CuentosException(400, "Falta " + que + "."); }
        return v;
    }

    private static String texto(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private static String actividad(Object o) {
        String a = texto(o).toLowerCase();
        if (!PRACTICA.equals(a) && !IMAGENES.equals(a)) {
            throw new CuentosException(400, "Actividad desconocida.");
        }
        return a;
    }

    private static Map<String, Object> mapa() { return new LinkedHashMap<String, Object>(); }

    private static boolean esDeActividad(Ejercicio e, String act) {
        if (IMAGENES.equals(act)) { return PalabrasRepository.IMAGEN.equals(e.tipo); }
        return PalabrasRepository.SILABAS.equals(e.tipo) || PalabrasRepository.SELECCION.equals(e.tipo);
    }

    static String emoji(String palabra) {
        String e = palabra == null ? null : EMOJI.get(palabra.trim().toLowerCase());
        return e == null ? "📘" : e;
    }

    /** Imagen a mostrar: la del ejercicio, si no la de la palabra; null si no hay (el front usa el emoji). */
    private static String imagen(String a, String b) {
        if (a != null && !a.trim().isEmpty()) { return a.trim(); }
        if (b != null && !b.trim().isEmpty()) { return b.trim(); }
        return null;
    }

    /** Pista del Gusanito Sabio: la frase de ejemplo con la palabra tapada. */
    static String pista(String palabra, String frase) {
        if (frase == null || frase.trim().isEmpty() || palabra == null) {
            return palabra == null || palabra.isEmpty() ? "" : "Empieza con la letra " + palabra.substring(0, 1).toUpperCase() + ".";
        }
        Matcher m = Pattern.compile(Pattern.quote(palabra), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(frase);
        if (!m.find()) { return "Empieza con la letra " + palabra.substring(0, 1).toUpperCase() + ". " + frase; }
        return m.replaceAll("____");
    }

    private static List<Object> opcionesRevueltas(Ejercicio e) {
        List<Opcion> copia = new ArrayList<Opcion>(e.opciones);
        Collections.shuffle(copia);          // en la BD la correcta siempre es la primera: se revuelven
        List<Object> lista = new ArrayList<Object>();
        for (Opcion o : copia) {
            Map<String, Object> m = mapa();
            m.put("id", o.id);
            m.put("texto", o.texto);           // es_correcta NUNCA sale del servidor
            lista.add(m);
        }
        return lista;
    }

    private void limpiarTickets() {
        if (tickets.size() < 500) { return; }
        long ahora = System.currentTimeMillis();
        for (Map.Entry<String, Ticket> e : tickets.entrySet()) {
            if (e.getValue().expira < ahora) { tickets.remove(e.getKey()); }
        }
    }

    // ------------------------------------------------------------------ estado de niveles
    /** Para cada nivel: [tieneContenido, completadoPractica, completadoImagenes, tienePractica, tieneImagenes] */
    private Map<Integer, boolean[]> estadoNiveles(List<Ejercicio> todos, Set<Integer> hechos) {
        Map<Integer, boolean[]> m = new HashMap<Integer, boolean[]>();
        Map<Integer, int[]> cuenta = new HashMap<Integer, int[]>();   // [totP, hechosP, totI, hechosI]
        for (Ejercicio e : todos) {
            int[] c = cuenta.get(e.nivel);
            if (c == null) { c = new int[4]; cuenta.put(e.nivel, c); }
            int base = esDeActividad(e, IMAGENES) ? 2 : 0;
            if (!esDeActividad(e, PRACTICA) && base == 0) { continue; }   // REPASO u otros tipos no cuentan
            c[base]++;
            if (hechos.contains(e.id)) { c[base + 1]++; }
        }
        for (int n = 1; n <= TOTAL_NIVELES; n++) {
            int[] c = cuenta.get(n);
            boolean[] b = new boolean[5];
            if (c != null) {
                b[3] = c[0] > 0;
                b[4] = c[2] > 0;
                b[0] = b[3] || b[4];
                b[1] = b[3] && c[1] >= c[0];
                b[2] = b[4] && c[3] >= c[2];
            }
            m.put(n, b);
        }
        return m;
    }

    private static boolean completado(boolean[] b) { return b != null && (b[1] || b[2]); }

    private boolean nivelAbierto(int nivel, Map<Integer, boolean[]> est) {
        return nivel == 1 || completado(est.get(nivel - 1));
    }

    // ------------------------------------------------------------------ MAPA
    public Map<String, Object> mapa(Object idUsuarioParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        List<Ejercicio> todos = repo.ejercicios(0);
        Set<Integer> hechos = nino == null ? new HashSet<Integer>() : repo.ejerciciosCompletados(nino);
        Map<Integer, Desbloqueo> desb = nino == null ? new HashMap<Integer, Desbloqueo>() : repo.desbloqueadas(nino);
        Map<Integer, boolean[]> est = estadoNiveles(todos, hechos);

        Map<Integer, int[]> porNivel = new HashMap<Integer, int[]>();    // [palabras, desbloqueadas]
        for (Palabra p : repo.palabras()) {
            int[] c = porNivel.get(p.nivel);
            if (c == null) { c = new int[2]; porNivel.put(p.nivel, c); }
            c[0]++;
            if (desb.containsKey(p.id)) { c[1]++; }
        }

        List<Object> niveles = new ArrayList<Object>();
        boolean hayContenido = false;
        for (int n = 1; n <= TOTAL_NIVELES; n++) {
            boolean[] b = est.get(n);
            hayContenido |= b[0];
            boolean abierto = b[0] && nivelAbierto(n, est);
            Map<String, Object> m = mapa();
            m.put("nivel", n);
            m.put("estado", !b[0] ? "bloqueado" : completado(b) ? "completado" : abierto ? "disponible" : "bloqueado");
            m.put(PRACTICA, !b[3] ? "sin_contenido" : b[1] ? "completado" : abierto ? "disponible" : "bloqueado");
            m.put(IMAGENES, !b[4] ? "sin_contenido" : b[2] ? "completado" : abierto ? "disponible" : "bloqueado");
            int[] c = porNivel.get(n);
            m.put("palabras", c == null ? 0 : c[0]);
            m.put("desbloqueadas", c == null ? 0 : c[1]);
            niveles.add(m);
        }
        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("hayContenido", hayContenido);
        out.put("perfilNino", nino != null);
        out.put("niveles", niveles);
        return out;
    }

    // ------------------------------------------------------------------ JUGAR UN NIVEL
    public Map<String, Object> jugar(Object idUsuarioParam, int nivel, Object actividadParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        String act = actividad(actividadParam);
        if (nivel < 1 || nivel > TOTAL_NIVELES) { throw new CuentosException(404, "Ese nivel no existe."); }

        Integer nino = repo.resolverNino(idUsuario);
        List<Ejercicio> todos = repo.ejercicios(0);
        Set<Integer> hechos = nino == null ? new HashSet<Integer>() : repo.ejerciciosCompletados(nino);
        Map<Integer, boolean[]> est = estadoNiveles(todos, hechos);
        if (!nivelAbierto(nivel, est)) {
            throw new CuentosException(403, "¡Completa el nivel anterior para desbloquear este!");
        }

        List<Ejercicio> delNivel = new ArrayList<Ejercicio>();
        for (Ejercicio e : todos) {
            if (e.nivel == nivel && esDeActividad(e, act)) { delNivel.add(e); }
        }
        if (delNivel.isEmpty()) {
            throw new CuentosException(404, "Todavía no hay actividades de este tipo en el nivel " + nivel + ".");
        }

        Map<Integer, Palabra> palabras = new HashMap<Integer, Palabra>();
        for (Palabra p : repo.palabras()) { if (p.nivel == nivel) { palabras.put(p.id, p); } }

        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("nivel", nivel);
        out.put("actividad", act);
        if (PRACTICA.equals(act)) {
            out.put("palabras", armarPractica(delNivel, palabras));
        } else {
            armarImagenes(delNivel, palabras, out);
        }

        boolean[] b = est.get(nivel);
        boolean ya = PRACTICA.equals(act) ? b[1] : b[2];
        String aviso = null;
        String ticket = null;
        if (nino == null) {
            aviso = "Puedes jugar, pero tu cuenta aún no tiene perfil de niño y no se guardará tu avance.";
        } else {
            limpiarTickets();
            ticket = UUID.randomUUID().toString();
            tickets.put(ticket, new Ticket(nino, nivel, act, ya));
        }
        out.put("yaCompletado", ya);
        out.put("ticket", ticket);
        out.put("aviso", aviso);
        return out;
    }

    /** Una "tarjeta" por palabra: sílabas + significado (casos de uso 7 y 8). */
    private List<Object> armarPractica(List<Ejercicio> ejercicios, Map<Integer, Palabra> palabras) {
        Map<Integer, Map<String, Object>> porPalabra = new LinkedHashMap<Integer, Map<String, Object>>();
        for (Ejercicio e : ejercicios) {
            Map<String, Object> t = porPalabra.get(e.idPalabra);
            if (t == null) {
                Palabra p = palabras.get(e.idPalabra);
                t = mapa();
                t.put("idPalabra", e.idPalabra);
                t.put("significado", p != null ? p.significado : "");
                t.put("pista", pista(e.palabra, p != null ? p.frase : null));
                t.put("imagen", imagen(e.urlImagen, p != null ? p.urlImagen : null));
                t.put("emoji", emoji(e.palabra));
                porPalabra.put(e.idPalabra, t);
            }
            Map<String, Object> ej = mapa();
            ej.put("idEjercicio", e.id);
            ej.put("enunciado", e.enunciado);
            ej.put("opciones", opcionesRevueltas(e));
            if (PalabrasRepository.SILABAS.equals(e.tipo)) {
                ej.put("patron", e.frase);                 // ej. "BA-____"
                t.put("silabas", ej);
            } else {
                ej.put("palabra", e.palabra);              // ¿Cuál es el significado de ...?
                t.put("significadoPregunta", ej);
            }
        }
        List<Object> lista = new ArrayList<Object>(porPalabra.values());
        Collections.shuffle(lista);
        return lista;
    }

    /** Tablero de "Relacionar con imágenes": imágenes revueltas + palabras revueltas (sin decir cuál va con cuál). */
    private void armarImagenes(List<Ejercicio> ejercicios, Map<Integer, Palabra> palabras, Map<String, Object> out) {
        List<Object> imagenes = new ArrayList<Object>();
        List<String> textos = new ArrayList<String>();
        for (Ejercicio e : ejercicios) {
            Palabra p = palabras.get(e.idPalabra);
            Map<String, Object> m = mapa();
            m.put("idEjercicio", e.id);
            m.put("imagen", imagen(e.urlImagen, p != null ? p.urlImagen : null));
            m.put("emoji", emoji(e.palabra));
            imagenes.add(m);
            textos.add(e.respuestaCorrecta != null ? e.respuestaCorrecta : e.palabra);
        }
        Collections.shuffle(imagenes);
        Collections.shuffle(textos);
        out.put("enunciado", ejercicios.get(0).enunciado);
        out.put("imagenes", imagenes);
        out.put("opciones", textos);
    }

    // ------------------------------------------------------------------ VALIDAR UNA RESPUESTA
    /**
     * Cuerpo: { idUsuario, idEjercicio, idOpcion | respuesta, modo: "juego" | "repaso" }
     * Respuesta: { ok, correcta, desbloqueada, palabra, respuestaCorrecta (solo IMAGEN_PALABRA al fallar) }
     */
    public Map<String, Object> validar(Map<String, Object> cuerpo) throws Exception {
        int idUsuario = idPositivo(cuerpo.get("idUsuario"), "el usuario");
        int idEjercicio = idPositivo(cuerpo.get("idEjercicio"), "el ejercicio");
        boolean repaso = "repaso".equalsIgnoreCase(texto(cuerpo.get("modo")));

        Ejercicio e = repo.ejercicio(idEjercicio);
        if (e == null) { throw new CuentosException(404, "Ese ejercicio no existe."); }

        boolean correcta;
        String respuesta;
        if (PalabrasRepository.IMAGEN.equals(e.tipo)) {
            respuesta = texto(cuerpo.get("respuesta"));
            if (respuesta.isEmpty()) { throw new CuentosException(400, "Elige una palabra."); }
            String esperada = e.respuestaCorrecta != null ? e.respuestaCorrecta : e.palabra;
            correcta = esperada != null && esperada.trim().equalsIgnoreCase(respuesta);
        } else {
            int idOpcion = idPositivo(cuerpo.get("idOpcion"), "la opción elegida");
            Opcion elegida = null;
            for (Opcion o : e.opciones) { if (o.id == idOpcion) { elegida = o; } }
            if (elegida == null) { throw new CuentosException(400, "Esa opción no pertenece al ejercicio."); }
            correcta = elegida.correcta;
            respuesta = elegida.texto;
        }

        Integer nino = repo.resolverNino(idUsuario);
        boolean desbloqueada = false;
        if (nino != null) {
            if (repaso) {
                repo.registrarRepaso(nino, e, respuesta, correcta);
            } else {
                desbloqueada = repo.registrarRespuesta(nino, e, respuesta, correcta);
            }
        }

        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("correcta", correcta);
        out.put("desbloqueada", desbloqueada);
        out.put("palabra", correcta || desbloqueada ? e.palabra : null);
        // Caso de uso 7, flujo alterno: al fallar se indica la respuesta correcta.
        out.put("respuestaCorrecta", !correcta && PalabrasRepository.IMAGEN.equals(e.tipo) ? e.respuestaCorrecta : null);
        out.put("guardado", nino != null);
        return out;
    }

    // ------------------------------------------------------------------ FINALIZAR
    /** Cuerpo: { idUsuario, ticket, aciertos, total }  (aciertos = respuestas correctas al primer intento) */
    public Map<String, Object> finalizar(Map<String, Object> cuerpo) throws Exception {
        int idUsuario = idPositivo(cuerpo.get("idUsuario"), "el usuario");
        int total = Math.max(1, entero(cuerpo.get("total"), 1));
        int aciertos = Math.max(0, Math.min(total, entero(cuerpo.get("aciertos"), 0)));
        int nivel = entero(cuerpo.get("nivel"), 0);
        String act = texto(cuerpo.get("actividad"));
        double p = (double) aciertos / total;
        int estrellas = p >= 0.9 ? 3 : (p >= 0.6 ? 2 : 1);

        String mensaje = "Jugaste sin perfil de niño: tu avance no se guardó.";
        boolean completadoAhora = false;
        boolean sumo = false;
        Ticket t = tickets.remove(texto(cuerpo.get("ticket")));
        Integer nino = repo.resolverNino(idUsuario);
        if (t != null && nino != null && t.idNino == nino && t.expira > System.currentTimeMillis()) {
            nivel = t.nivel;
            act = t.actividad;
            Map<Integer, boolean[]> est = estadoNiveles(repo.ejercicios(0), repo.ejerciciosCompletados(nino));
            boolean[] b = est.get(nivel);
            completadoAhora = PRACTICA.equals(act) ? b[1] : b[2];
            if (completadoAhora && !t.yaCompletado) {
                repo.sumarEstrellas(nino, nivel, estrellas);
                sumo = true;
            }
            mensaje = sumo ? "¡Ganaste " + estrellas + (estrellas == 1 ? " estrella" : " estrellas") + "! Tu avance quedó guardado."
                    : completadoAhora ? "Tu avance quedó guardado. (Las estrellas se ganan la primera vez que completas el nivel.)"
                    : "Tu avance quedó guardado. Responde bien todos los ejercicios para completar el nivel.";
        } else if (nino != null) {
            mensaje = "Tus respuestas se guardaron, pero no pudimos cerrar el nivel. Vuelve a abrirlo desde el mapa.";
        }

        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("nivel", nivel);
        out.put("actividad", act);
        out.put("aciertos", aciertos);
        out.put("total", total);
        out.put("estrellas", estrellas);
        out.put("estrellasSumadas", sumo);
        out.put("nivelCompletado", completadoAhora);
        out.put("siguienteNivel", completadoAhora && nivel < TOTAL_NIVELES ? Integer.valueOf(nivel + 1) : null);
        out.put("mensaje", mensaje);
        return out;
    }

    // ------------------------------------------------------------------ MIS PALABRAS (Diccionario)
    public Map<String, Object> misPalabras(Object idUsuarioParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        Map<Integer, Desbloqueo> desb = nino == null ? new HashMap<Integer, Desbloqueo>() : repo.desbloqueadas(nino);
        Map<Integer, Integer> idRepaso = new HashMap<Integer, Integer>();
        for (Ejercicio e : repo.ejercicios(0)) {
            if (PalabrasRepository.SELECCION.equals(e.tipo)) { idRepaso.put(e.idPalabra, e.id); }
        }

        List<Object> lista = new ArrayList<Object>();
        for (Palabra p : repo.palabras()) {
            Desbloqueo d = desb.get(p.id);
            Map<String, Object> m = mapa();
            m.put("idPalabra", p.id);
            m.put("nivel", p.nivel);
            m.put("desbloqueada", d != null);
            if (d != null) {                           // el contenido solo viaja si ya la desbloqueó
                m.put("palabra", p.palabra);
                m.put("significado", p.significado);
                m.put("ejemplo", p.frase);
                m.put("imagen", imagen(p.urlImagen, null));
                m.put("emoji", emoji(p.palabra));
                m.put("audio", p.urlAudio);
                m.put("vecesRepasada", d.vecesRepasada);
                m.put("puedeRepasar", idRepaso.containsKey(p.id));
            }
            lista.add(m);
        }
        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("perfilNino", nino != null);
        out.put("total", desb.size());
        out.put("palabras", lista);
        return out;
    }

    // ------------------------------------------------------------------ REPASO
    public Map<String, Object> repaso(Object idUsuarioParam, int idPalabra) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        if (nino == null || !repo.desbloqueadas(nino).containsKey(idPalabra)) {
            throw new CuentosException(403, "Primero desbloquea esta palabra jugando.");
        }
        Palabra p = repo.palabra(idPalabra);
        Ejercicio sel = null;
        if (p != null) {
            for (Ejercicio e : repo.ejercicios(p.nivel)) {
                if (e.idPalabra == idPalabra && PalabrasRepository.SELECCION.equals(e.tipo)) { sel = e; }
            }
        }
        if (sel == null || sel.opciones.size() < 2) {
            throw new CuentosException(404, "Esta palabra todavía no tiene actividad de repaso.");
        }
        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("idEjercicio", sel.id);
        out.put("palabra", p.palabra);
        out.put("enunciado", sel.enunciado);
        out.put("opciones", opcionesRevueltas(sel));
        out.put("pista", pista(p.palabra, p.frase));
        return out;
    }

    // ------------------------------------------------------------------ CONTROL PARENTAL
    public Map<String, Object> progreso(Object idUsuarioParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        if (nino == null) { throw new CuentosException(404, "Esta cuenta no tiene perfil de niño."); }
        Map<String, Object> mapaNiveles = mapa(idUsuario);
        Map<Integer, Desbloqueo> desb = repo.desbloqueadas(nino);
        int[] intentos = repo.contarIntentos(nino);

        List<Object> palabras = new ArrayList<Object>();
        for (Palabra p : repo.palabras()) {
            Desbloqueo d = desb.get(p.id);
            if (d == null) { continue; }
            Map<String, Object> m = mapa();
            m.put("palabra", p.palabra);
            m.put("nivel", p.nivel);
            m.put("fechaDesbloqueo", d.fecha == null ? null : d.fecha.toString());
            m.put("vecesRepasada", d.vecesRepasada);
            palabras.add(m);
        }
        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("niveles", mapaNiveles.get("niveles"));
        out.put("palabrasDesbloqueadas", palabras);
        out.put("aciertos", intentos[0]);
        out.put("errores", intentos[1]);
        out.put("estrellas", repo.estrellasModulo(nino));
        return out;
    }

    /** Solo pruebas: borra el avance del módulo de un niño. */
    public Map<String, Object> reiniciar(Object idUsuarioParam) throws Exception {
        int idUsuario = idPositivo(idUsuarioParam, "el usuario");
        Integer nino = repo.resolverNino(idUsuario);
        if (nino == null) { throw new CuentosException(404, "Esta cuenta no tiene perfil de niño."); }
        Map<String, Object> out = mapa();
        out.put("ok", true);
        out.put("filasBorradas", repo.reiniciar(nino));
        return out;
    }
}
