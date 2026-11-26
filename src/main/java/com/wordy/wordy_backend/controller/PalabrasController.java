package com.wordy.wordy_backend.controller;

import com.wordy.wordy_backend.service.CuentosException;
import com.wordy.wordy_backend.service.PalabrasService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * PalabrasController.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/controller/PalabrasController.java
 *
 * API REST del módulo Aprende palabras (mismo estilo que CuentosController: "ok" true/false + "error").
 *
 *   GET  /api/palabras/mapa?idUsuario=N                          estado de los 5 niveles por actividad
 *   GET  /api/palabras/nivel/{n}?actividad=practica|imagenes&idUsuario=N   ejercicios SIN respuestas + ticket
 *   POST /api/palabras/validar      {idUsuario, idEjercicio, idOpcion | respuesta, modo}
 *   POST /api/palabras/finalizar    {idUsuario, ticket, aciertos, total}
 *   GET  /api/palabras/mis-palabras?idUsuario=N                  Diccionario del gusanito
 *   GET  /api/palabras/repaso/{idPalabra}?idUsuario=N            pregunta de repaso (4 opciones)
 *   GET  /api/palabras/progreso/{idUsuario}                      resumen para Control Parental
 *   POST /api/palabras/reiniciar    {idUsuario}                  SOLO PRUEBAS: borra el avance del módulo
 */
@RestController
@RequestMapping("/api/palabras")
@CrossOrigin(origins = "*")
public class PalabrasController {

    private static final Logger LOG = Logger.getLogger(PalabrasController.class.getName());

    private final PalabrasService servicio;

    public PalabrasController(PalabrasService servicio) {
        this.servicio = servicio;
    }

    private interface Accion { Object ejecutar() throws Exception; }

    private ResponseEntity<?> responder(Accion accion) {
        try {
            return ResponseEntity.ok(accion.ejecutar());
        } catch (CuentosException e) {
            return ResponseEntity.status(e.getEstado()).body(error(e.getMessage()));
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Error en /api/palabras", e);
            return ResponseEntity.status(500).body(error("No pudimos completar la acción. Intenta de nuevo."));
        }
    }

    private static Map<String, Object> error(String mensaje) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", false);
        m.put("error", mensaje);
        return m;
    }

    @GetMapping("/mapa")
    public ResponseEntity<?> mapa(@RequestParam(name = "idUsuario", required = false) String idUsuario) {
        return responder(() -> servicio.mapa(idUsuario));
    }

    @GetMapping("/nivel/{nivel}")
    public ResponseEntity<?> nivel(@PathVariable("nivel") int nivel,
                                   @RequestParam(name = "actividad", required = false) String actividad,
                                   @RequestParam(name = "idUsuario", required = false) String idUsuario) {
        return responder(() -> servicio.jugar(idUsuario, nivel, actividad));
    }

    @PostMapping("/validar")
    public ResponseEntity<?> validar(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> servicio.validar(cuerpo));
    }

    @PostMapping("/finalizar")
    public ResponseEntity<?> finalizar(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> servicio.finalizar(cuerpo));
    }

    @GetMapping("/mis-palabras")
    public ResponseEntity<?> misPalabras(@RequestParam(name = "idUsuario", required = false) String idUsuario) {
        return responder(() -> servicio.misPalabras(idUsuario));
    }

    @GetMapping("/repaso/{idPalabra}")
    public ResponseEntity<?> repaso(@PathVariable("idPalabra") int idPalabra,
                                    @RequestParam(name = "idUsuario", required = false) String idUsuario) {
        return responder(() -> servicio.repaso(idUsuario, idPalabra));
    }

    @GetMapping("/progreso/{idUsuario}")
    public ResponseEntity<?> progreso(@PathVariable("idUsuario") String idUsuario) {
        return responder(() -> servicio.progreso(idUsuario));
    }

    @PostMapping("/reiniciar")
    public ResponseEntity<?> reiniciar(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> servicio.reiniciar(cuerpo.get("idUsuario")));
    }
}
