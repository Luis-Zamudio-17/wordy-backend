package com.wordy.wordy_backend.controller;

import com.wordy.wordy_backend.service.AvalamientoService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/avalamiento")
@CrossOrigin(origins = "*")
public class AvalamientoController {
    private final AvalamientoService service;
    public AvalamientoController(AvalamientoService service) { this.service = service; }

    @GetMapping("/info")
    public ResponseEntity<?> consultarInfo(@RequestParam int idUsuario) {
        try { return ResponseEntity.ok(service.consultarInfo(idUsuario)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible consultar la información académica.")); }
    }

    @PutMapping("/info")
    public ResponseEntity<?> actualizarInfo(@RequestBody Map<String,Object> body) {
        try { return ResponseEntity.ok(service.actualizarInfo(body)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible guardar la información académica.")); }
    }

    @GetMapping("/contenido")
    public ResponseEntity<?> contenido(@RequestParam int idUsuario, @RequestParam(defaultValue="PENDIENTE") String estado) {
        try { return ResponseEntity.ok(service.contenido(idUsuario, estado)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible consultar el contenido.")); }
    }

    @GetMapping("/detalle")
    public ResponseEntity<?> detalle(@RequestParam int idUsuario, @RequestParam int idContenido, @RequestParam String tipo) {
        try { return ResponseEntity.ok(service.detalle(idUsuario, idContenido, tipo)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible consultar el detalle del contenido.")); }
    }

    @PostMapping("/revisar")
    public ResponseEntity<?> revisar(@RequestBody Map<String,Object> body) {
        try { return ResponseEntity.ok(service.revisar(body)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible registrar la revisión.")); }
    }

    @PostMapping("/baja")
    public ResponseEntity<?> darDeBaja(@RequestBody Map<String,Object> body) {
        try { return ResponseEntity.ok(service.darDeBaja(body)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible dar de baja el contenido.")); }
    }

    @GetMapping("/historial")
    public ResponseEntity<?> historial(@RequestParam int idUsuario) {
        try { return ResponseEntity.ok(service.historial(idUsuario)); }
        catch (AvalamientoService.Error e) { return ResponseEntity.status(e.status).body(Map.of("ok", false, "error", e.getMessage())); }
        catch (Exception e) { return ResponseEntity.internalServerError().body(Map.of("ok", false, "error", "No fue posible consultar el historial.")); }
    }
}
