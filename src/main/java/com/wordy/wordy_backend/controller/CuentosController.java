package com.wordy.wordy_backend.controller;

import com.wordy.wordy_backend.service.CuentosException;
import com.wordy.wordy_backend.service.CuentosService;
import org.springframework.http.MediaType;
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
 * CuentosController.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/controller/CuentosController.java
 *
 * API REST del módulo Cuenta cuentos (mismo estilo que LoginController: /api/..., CORS abierto).
 * Todas las respuestas llevan "ok": true/false; si falla, "error" trae el mensaje para el niño.
 *
 *   GET  /api/cuentos/mapa?idUsuario=N            estado de los 5 niveles
 *   GET  /api/cuentos/nivel/{nivel}?idUsuario=N   cuento + preguntas (SIN respuestas) + ticket
 *   POST /api/cuentos/validar                     {idHueco, respuesta}  -> {ok, palabra}
 *   POST /api/cuentos/finalizar                   califica la trivia y guarda el avance
 *   GET  /api/cuentos/progreso/{idUsuario}        historial para Control Parental
 *   GET  /api/cuentos/guion                       texto de los audios por grabar (solo desarrollo)
 */
@RestController
@RequestMapping("/api/cuentos")
@CrossOrigin(origins = "*")   // igual que LoginController: permite llamar desde el sitio estático
public class CuentosController {

    private static final Logger LOG = Logger.getLogger(CuentosController.class.getName());

    private final CuentosService servicio;

    public CuentosController(CuentosService servicio) {
        this.servicio = servicio;
    }

    /** Ejecuta una acción y convierte los errores en respuestas JSON claras. */
    private interface Accion { Object ejecutar() throws Exception; }

    private ResponseEntity<?> responder(Accion accion) {
        try {
            return ResponseEntity.ok(accion.ejecutar());
        } catch (CuentosException e) {
            return ResponseEntity.status(e.getEstado()).body(error(e.getMessage()));
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Error en /api/cuentos", e);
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
                                   @RequestParam(name = "idUsuario", required = false) String idUsuario) {
        return responder(() -> servicio.abrir(idUsuario, nivel));
    }

    @PostMapping("/validar")
    public ResponseEntity<?> validar(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> servicio.validar(cuerpo));
    }

    @PostMapping("/finalizar")
    public ResponseEntity<?> finalizar(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> servicio.finalizar(cuerpo));
    }

    @GetMapping("/progreso/{idUsuario}")
    public ResponseEntity<?> progreso(@PathVariable("idUsuario") String idUsuario) {
        return responder(() -> servicio.historial(idUsuario));
    }

    @GetMapping(value = "/guion", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<?> guion() {
        try {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/plain;charset=UTF-8")).body(servicio.guion());
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Error en /api/cuentos/guion", e);
            return ResponseEntity.status(500).contentType(MediaType.parseMediaType("text/plain;charset=UTF-8")).body("No se pudo leer la base de datos.");
        }
    }
}
