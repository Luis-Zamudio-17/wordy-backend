package com.wordy.wordy_backend.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cuento.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/model/Cuento.java
 *
 * MODELO (solo datos). Lo llena CuentosRepository leyendo la BD:
 *   CUENTO -> CUENTO_ESCENA -> HUECO_CUENTO -> OPCION_HUECO
 *   CUENTO -> PREGUNTA_CUENTO -> OPCION_PREGUNTA
 *
 * Lo más importante: aMapaCliente() arma lo que recibe el navegador (Spring lo convierte a JSON) SIN indicar
 * cuál opción es la correcta. La respuesta se revisa en el servidor (accion=validarHueco).
 */
public class Cuento {

    public static final int TOTAL_NIVELES = 5;

    // ------------------------------------------------------------------ clases internas
    public static class Opcion {
        public final int id;
        public final String texto;
        public final boolean correcta;
        public Opcion(int id, String texto, boolean correcta) {
            this.id = id; this.texto = texto; this.correcta = correcta;
        }
    }

    public static class Hueco {
        public final int id, orden;
        public final String antes, despues;
        public final List<Opcion> opciones = new ArrayList<Opcion>();
        public Hueco(int id, int orden, String antes, String despues) {
            this.id = id; this.orden = orden;
            this.antes = antes == null ? "" : antes;
            this.despues = despues == null ? "" : despues;
        }
        public Opcion correcta() {
            for (Opcion o : opciones) { if (o.correcta) { return o; } }
            return null;
        }
        private int cuantasCorrectas() {
            int n = 0;
            for (Opcion o : opciones) { if (o.correcta) { n++; } }
            return n;
        }
        /** Un hueco sirve si tiene al menos 2 opciones y EXACTAMENTE 1 correcta. */
        public boolean esValido() { return opciones.size() >= 2 && cuantasCorrectas() == 1; }
        /** Opciones en orden aleatorio (cambia cada vez que se abre el cuento). */
        public List<Opcion> mezcladas() {
            List<Opcion> l = new ArrayList<Opcion>(opciones);
            Collections.shuffle(l);
            return l;
        }
    }

    public static class Escena {
        public final int id, orden;
        public final String texto, ilustracion, audio;
        public final Double inicio, fin;              // segundos (solo si usas UN mp3 por cuento)
        public final List<Hueco> huecos = new ArrayList<Hueco>();
        public Escena(int id, int orden, String texto, String ilustracion, String audio, Double inicio, Double fin) {
            this.id = id; this.orden = orden; this.texto = texto == null ? "" : texto;
            this.ilustracion = ilustracion; this.audio = audio; this.inicio = inicio; this.fin = fin;
        }
        /** Solo se usa el primer hueco de la escena (regla: máximo 1 por escena). */
        public Hueco hueco() { return huecos.isEmpty() ? null : huecos.get(0); }
        public boolean tieneTramo() { return inicio != null && fin != null && fin.doubleValue() > inicio.doubleValue(); }
    }

    public static class Pregunta {
        public final int id, orden;
        public final String enunciado;
        public final List<Opcion> opciones = new ArrayList<Opcion>();
        public Pregunta(int id, int orden, String enunciado) {
            this.id = id; this.orden = orden; this.enunciado = enunciado;
        }
        public Opcion correcta() {
            for (Opcion o : opciones) { if (o.correcta) { return o; } }
            return null;
        }
        public Opcion opcionPorId(int idOpcion) {
            for (Opcion o : opciones) { if (o.id == idOpcion) { return o; } }
            return null;
        }
        public boolean esValida() {
            int n = 0;
            for (Opcion o : opciones) { if (o.correcta) { n++; } }
            return opciones.size() >= 2 && n == 1;
        }
    }

    // ------------------------------------------------------------------ datos
    public int id, nivel;
    public String sinopsis, titulo, descripcion, urlPortada, urlAudio;
    public final List<Escena> escenas = new ArrayList<Escena>();
    public final List<Pregunta> preguntas = new ArrayList<Pregunta>();

    // ------------------------------------------------------------------ título y descripción
    /** El título vive al inicio de CUENTO.sinopsis con el formato "Título | descripción". */
    public static String tituloDe(String sinopsis, int nivel) {
        if (sinopsis != null) {
            int i = sinopsis.indexOf(" | ");
            if (i > 0) { return sinopsis.substring(0, i).trim(); }
        }
        return "Cuento " + nivel;
    }

    public static String descripcionDe(String sinopsis) {
        if (sinopsis == null) { return ""; }
        int i = sinopsis.indexOf(" | ");
        return i > 0 ? sinopsis.substring(i + 3).trim() : sinopsis.trim();
    }

    public String tituloNivel() { return "Nivel " + nivel + " - " + titulo; }

    // ------------------------------------------------------------------ utilidades
    /**
     * Quita lo que no sirve para jugar (escenas sin texto, huecos mal armados, preguntas
     * mal armadas) para que la página nunca se rompa por un dato incompleto en la BD.
     */
    public void depurar() {
        for (int i = escenas.size() - 1; i >= 0; i--) {
            Escena e = escenas.get(i);
            for (int k = e.huecos.size() - 1; k >= 0; k--) {
                if (!e.huecos.get(k).esValido()) { e.huecos.remove(k); }
            }
            if (e.texto.trim().isEmpty()) { escenas.remove(i); }
        }
        for (int i = preguntas.size() - 1; i >= 0; i--) {
            if (!preguntas.get(i).esValida()) { preguntas.remove(i); }
        }
    }

    public int totalHuecos() {
        int n = 0;
        for (Escena e : escenas) { if (e.hueco() != null) { n++; } }
        return n;
    }

    /** Ilustración de la primera escena (o la portada si no tiene). */
    public String ilustracionInicial() {
        for (Escena e : escenas) {
            if (e.ilustracion != null && !e.ilustracion.trim().isEmpty()) { return e.ilustracion; }
        }
        return urlPortada;
    }

    /** Datos del cuento para el navegador. NO incluye cuál opción es la correcta. */
    public Map<String, Object> aMapaCliente() {
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        r.put("id", id);
        r.put("nivel", nivel);
        r.put("titulo", titulo);
        r.put("tituloNivel", tituloNivel());
        r.put("portada", urlPortada);
        r.put("ilustracionInicial", ilustracionInicial());
        List<Object> lista = new ArrayList<Object>();
        for (Escena e : escenas) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("texto", e.texto);
            m.put("audio", audioDe(e));
            if (e.tieneTramo()) {
                m.put("inicio", e.inicio);
                m.put("fin", e.fin);
            }
            if (e.ilustracion != null && !e.ilustracion.trim().isEmpty()) {
                m.put("ilustracion", e.ilustracion.trim());
            }
            Hueco h = e.hueco();
            if (h != null) {
                Map<String, Object> hm = new LinkedHashMap<String, Object>();
                hm.put("id", h.id);
                hm.put("antes", h.antes);
                hm.put("despues", h.despues);
                List<String> ops = new ArrayList<String>();
                for (Opcion o : h.mezcladas()) { ops.add(o.texto); }
                hm.put("opciones", ops);
                m.put("hueco", hm);
            }
            lista.add(m);
        }
        r.put("escenas", lista);
        return r;
    }

    /** Preguntas de la trivia para el navegador (sin indicar la correcta). */
    public List<Object> preguntasCliente() {
        List<Object> lista = new ArrayList<Object>();
        for (Pregunta p : preguntas) {
            Map<String, Object> pm = new LinkedHashMap<String, Object>();
            pm.put("id", p.id);
            pm.put("enunciado", p.enunciado);
            List<Object> ops = new ArrayList<Object>();
            for (Opcion o : p.opciones) {
                Map<String, Object> om = new LinkedHashMap<String, Object>();
                om.put("id", o.id);
                om.put("texto", o.texto);
                ops.add(om);
            }
            pm.put("opciones", ops);
            lista.add(pm);
        }
        return lista;
    }

    /**
     * Audio de una escena: el suyo (forma A) o, si no tiene pero sí un tramo, el mp3 único del
     * cuento (forma B). Una escena sin audio ni tramo NO usa el mp3 del cuento (leerá la voz del navegador).
     */
    private String audioDe(Escena e) {
        if (e.audio != null && !e.audio.trim().isEmpty()) { return e.audio.trim(); }
        if (e.tieneTramo() && urlAudio != null && !urlAudio.trim().isEmpty()) { return urlAudio.trim(); }
        return null;
    }
}
