package com.wordy.wordy_backend.controller;

import com.wordy.wordy_backend.repository.NinoRepository;
import com.wordy.wordy_backend.repository.NinoRepository.Cuenta;
import com.wordy.wordy_backend.repository.NinoRepository.Resumen;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NinoController.java
 * Ubicación (repo wordy-backend): src/main/java/com/wordy/wordy_backend/controller/NinoController.java
 *
 * Datos del niño que comparten WEB y ANDROID (mismo estilo: "ok" true/false + "error"):
 *
 *   GET  /api/nino/resumen?idUsuario=N[&hoy=AAAA-MM-DD]   estrellas + racha (pantalla de inicio)
 *   POST /api/nino/dia        {idUsuario, hoy}              marca hoy como día jugado -> {racha}
 *   POST /api/nino/vincular   {idTutor, usuarioNino, contrasenaNino, correoNino}   Control Parental (CU 10)
 *   GET  /api/nino/vinculados?idTutor=N                     niños del tutor (CU 11)
 *
 * "hoy" es la fecha LOCAL del dispositivo: Azure trabaja en UTC y en México la noche ya es "mañana" en UTC.
 */
@RestController
@RequestMapping("/api/nino")
@CrossOrigin(origins = "*")
public class NinoController {

    private static final Logger LOG = Logger.getLogger(NinoController.class.getName());

    private final NinoRepository repo;

    public NinoController(NinoRepository repo) {
        this.repo = repo;
    }

    // ------------------------------------------------------------------ utilidades
    private static class Fallo extends RuntimeException {
        final int estado;
        Fallo(int estado, String mensaje) { super(mensaje); this.estado = estado; }
    }

    private interface Accion { Object ejecutar() throws Exception; }

    private ResponseEntity<?> responder(Accion accion) {
        try {
            return ResponseEntity.ok(accion.ejecutar());
        } catch (Fallo e) {
            return ResponseEntity.status(e.estado).body(error(e.getMessage()));
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Error en /api/nino", e);
            return ResponseEntity.status(500).body(error("No pudimos completar la acción. Intenta de nuevo."));
        }
    }

    private static Map<String, Object> error(String mensaje) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", false);
        m.put("error", mensaje);
        return m;
    }

    private static int entero(Object o) {
        if (o instanceof Number) { return ((Number) o).intValue(); }
        if (o != null) {
            try { return Integer.parseInt(String.valueOf(o).trim()); } catch (NumberFormatException e) { return -1; }
        }
        return -1;
    }

    private static String texto(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    /** Fecha del cliente si es válida y está a ±1 día de la del servidor; si no, la del servidor. */
    private static LocalDate hoy(Object param) {
        LocalDate servidor = LocalDate.now();
        try {
            LocalDate cliente = LocalDate.parse(texto(param));
            if (!cliente.isBefore(servidor.minusDays(1)) && !cliente.isAfter(servidor.plusDays(1))) { return cliente; }
        } catch (Exception e) { /* se usa la del servidor */ }
        return servidor;
    }

    // ------------------------------------------------------------------ endpoints
    @GetMapping("/resumen")
    public ResponseEntity<?> resumen(@RequestParam(name = "idUsuario", required = false) String idUsuario,
                                     @RequestParam(name = "hoy", required = false) String hoy) {
        return responder(() -> {
            int id = entero(idUsuario);
            if (id <= 0) { throw new Fallo(400, "Falta el usuario."); }
            Resumen r = repo.resumen(id);
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", true);
            out.put("perfilNino", r != null);
            if (r != null) {
                LocalDate dia = hoy(hoy);
                // la racha se recalcula con la fecha local del cliente
                out.put("estrellas", r.estrellas);
                out.put("racha", NinoRepository.rachaVigente(r.rachaGuardada, r.ultimoDia, dia));
                out.put("nombre", r.nombre);
                out.put("jugoHoy", dia.equals(r.ultimoDia));
            } else {
                out.put("estrellas", 0);
                out.put("racha", 0);
            }
            return out;
        });
    }

    @PostMapping("/dia")
    public ResponseEntity<?> dia(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> {
            int id = entero(cuerpo.get("idUsuario"));
            if (id <= 0) { throw new Fallo(400, "Falta el usuario."); }
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", true);
            if (repo.resumen(id) == null) {
                out.put("perfilNino", false);
                out.put("racha", 0);
                return out;
            }
            out.put("perfilNino", true);
            out.put("racha", repo.registrarDia(id, hoy(cuerpo.get("hoy"))));
            return out;
        });
    }

    /** CU 10 - Vincular perfil de niño. */
    @PostMapping("/vincular")
    public ResponseEntity<?> vincular(@RequestBody Map<String, Object> cuerpo) {
        return responder(() -> {
            int idTutor = entero(cuerpo.get("idTutor"));
            String usuario = texto(cuerpo.get("usuarioNino"));
            String contrasena = cuerpo.get("contrasenaNino") == null ? "" : String.valueOf(cuerpo.get("contrasenaNino"));
            String correo = texto(cuerpo.get("correoNino"));
            if (idTutor <= 0) { throw new Fallo(400, "Falta el tutor."); }
            if (usuario.isEmpty() || contrasena.isEmpty()) { throw new Fallo(400, "Escribe el usuario y la contraseña del niño."); }

            Integer rol = repo.rolDe(idTutor);
            if (rol == null || rol.intValue() != NinoRepository.ROL_TUTOR) {
                throw new Fallo(403, "Solo una cuenta de tutor puede vincular niños.");
            }
            Cuenta c = repo.cuentaPorUsuario(usuario);
            if (c == null || c.idRol != NinoRepository.ROL_NINO) {
                throw new Fallo(404, "No se encontró ningún niño con ese usuario.");
            }
            if (!contrasena.equals(c.contrasena)) {      // misma comparación que LoginController (texto plano)
                throw new Fallo(401, "La contraseña del niño no es correcta.");
            }
            if (!correo.isEmpty() && c.correo != null && !c.correo.trim().isEmpty()
                    && !c.correo.trim().equalsIgnoreCase(correo)) {
                throw new Fallo(400, "El correo no coincide con el registrado para ese niño.");
            }

            repo.crearPerfilSiFalta(c.idUsuario);        // cuentas antiguas sin PERFIL_NINO
            Resumen r = repo.resumen(c.idUsuario);
            if (r.idTutor != null && r.idTutor.intValue() != idTutor && "VINCULADO".equals(r.estado)) {
                throw new Fallo(409, "Este perfil ya está vinculado a otra cuenta.");
            }
            repo.vincular(c.idUsuario, idTutor);

            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", true);
            out.put("mensaje", "Perfil vinculado correctamente.");
            out.put("nino", NinoRepository.aMapa(repo.resumen(c.idUsuario)));
            return out;
        });
    }

    /** CU 11 - Lista de niños vinculados al tutor (el progreso se pide a /api/cuentos y /api/palabras). */
    @GetMapping("/vinculados")
    public ResponseEntity<?> vinculados(@RequestParam(name = "idTutor", required = false) String idTutor) {
        return responder(() -> {
            int id = entero(idTutor);
            if (id <= 0) { throw new Fallo(400, "Falta el tutor."); }
            List<Object> ninos = new ArrayList<Object>();
            for (Integer idNino : repo.ninosDeTutor(id)) {
                Resumen r = repo.resumen(idNino);
                if (r != null) { ninos.add(NinoRepository.aMapa(r)); }
            }
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", true);
            out.put("ninos", ninos);
            return out;
        });
    }
}
