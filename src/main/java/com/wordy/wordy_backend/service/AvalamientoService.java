package com.wordy.wordy_backend.service;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AvalamientoService {
    public static final int ROL_TUTOR = 1, ROL_PSICOPEDAGOGO = 4;
    private final JdbcTemplate db;
    public AvalamientoService(JdbcTemplate db) { this.db = db; }

    public static class Error extends RuntimeException {
        public final int status;
        public Error(int status, String message) { super(message); this.status = status; }
    }
    private int rol(int id) {
        List<Integer> r = db.query("SELECT id_rol FROM USUARIO WHERE id_usuario=? AND activo=1", (rs,n)->rs.getInt(1), id);
        if (r.isEmpty()) throw new Error(401,"La sesión no es válida o la cuenta está inactiva.");
        return r.get(0);
    }
    private void tutorOPsicopedagogo(int id) { int r=rol(id); if(r!=ROL_TUTOR && r!=ROL_PSICOPEDAGOGO) throw new Error(403,"No tienes permiso para consultar Avalamiento."); }
    private void psicopedagogo(int id) { if(rol(id)!=ROL_PSICOPEDAGOGO) throw new Error(403,"Esta acción solo está disponible para el psicopedagogo."); }
    private int entero(Object o) { try { return Integer.parseInt(String.valueOf(o)); } catch(Exception e) { return -1; } }
    private String texto(Object o) { return o==null?"":String.valueOf(o).trim(); }
    private Map<String,Object> infoRow() {
        List<Map<String,Object>> rows=db.query("SELECT tipo,titulo,descripcion FROM INFO_ACADEMICA ORDER BY orden,id_info", (rs,n)-> {
            Map<String,Object> m=new LinkedHashMap<>(); m.put("tipo",rs.getString("tipo")); m.put("titulo",rs.getString("titulo")); return m;
        });
        StringBuilder finalidad=new StringBuilder(), estudios=new StringBuilder();
        for(Map<String,Object> row:rows){ String tipo=String.valueOf(row.get("tipo")); String valor=String.valueOf(row.get("descripcion"));
            if("FINALIDAD".equalsIgnoreCase(tipo)){ if(finalidad.length()>0) finalidad.append("\n\n"); finalidad.append(valor); }
            else if("ESTUDIO".equalsIgnoreCase(tipo)){ if(estudios.length()>0) estudios.append("\n\n"); estudios.append(valor); }
        }
        Map<String,Object> out=new LinkedHashMap<>(); out.put("id",0); out.put("finalidad",finalidad.toString()); out.put("estudios",estudios.toString()); return out;
    }
    public Map<String,Object> consultarInfo(int idUsuario) {
        tutorOPsicopedagogo(idUsuario);
        Map<String,Object> out=new LinkedHashMap<>(); out.put("ok",true); out.put("informacion",infoRow());
        out.put("fuentes",db.query("SELECT id_fuente, titulo, autor, anio, editorial, url FROM FUENTE_BIBLIOGRAFICA ORDER BY orden, id_fuente", (rs,n)->fuente(rs)));
        return out;
    }
    private Map<String,Object> fuente(ResultSet rs) throws java.sql.SQLException {
        Map<String,Object> m=new LinkedHashMap<>(); m.put("id",rs.getInt("id_fuente")); m.put("titulo",rs.getString("titulo")); m.put("autores",rs.getString("autor")); m.put("anio",(Integer)rs.getObject("anio")); m.put("editorial",rs.getString("editorial")); m.put("url",rs.getString("url")); return m;
    }
    @Transactional
    public Map<String,Object> actualizarInfo(Map<String,Object> b) {
        int id=entero(b.get("idUsuario")); psicopedagogo(id);
        String finalidad=texto(b.get("finalidad")), estudios=texto(b.get("estudios"));
        if(finalidad.isBlank() || estudios.isBlank()) throw new Error(400,"La finalidad educativa y los estudios son obligatorios.");
        db.update("DELETE FROM FUENTE_BIBLIOGRAFICA WHERE id_info IN (SELECT id_info FROM INFO_ACADEMICA WHERE tipo IN ('FINALIDAD','ESTUDIO'))");
        db.update("DELETE FROM INFO_ACADEMICA WHERE tipo IN ('FINALIDAD','ESTUDIO')");
        db.update("INSERT INTO INFO_ACADEMICA(tipo,titulo,descripcion,orden,id_usuario_edicion,fecha_actualizacion) VALUES('FINALIDAD','Finalidad educativa',?,?,?,SYSDATETIME())",finalidad,1,id);
        db.update("INSERT INTO INFO_ACADEMICA(tipo,titulo,descripcion,orden,id_usuario_edicion,fecha_actualizacion) VALUES('ESTUDIO','Estudios',?,?,?,SYSDATETIME())",estudios,2,id);
        Integer idInfoFinalidad=db.queryForObject("SELECT TOP 1 id_info FROM INFO_ACADEMICA WHERE tipo='FINALIDAD' ORDER BY id_info DESC", Integer.class);
        List<Map<String,Object>> fuentes=b.get("fuentes") instanceof List?(List<Map<String,Object>>)b.get("fuentes"):Collections.emptyList();
        int orden=1;
        for(Map<String,Object> f:fuentes){ String titulo=texto(f.get("titulo")); if(titulo.isBlank()) continue;
            String autor=texto(f.get("autores")), editorial=texto(f.get("editorial")), url=texto(f.get("url"));
            Integer anio=f.get("anio")==null||texto(f.get("anio")).isBlank()?null:entero(f.get("anio"));
            db.update("INSERT INTO FUENTE_BIBLIOGRAFICA(id_info,autor,titulo,anio,editorial,url,orden,id_usuario_edicion,fecha_actualizacion) VALUES(?,?,?,?,?,?,?, ?,SYSDATETIME())",idInfoFinalidad,autor,titulo,anio,editorial,url,orden++,id);
        }
        return Map.of("ok",true,"mensaje","Información académica actualizada.");
    }
    public Map<String,Object> contenido(int idUsuario,String estado) {
        psicopedagogo(idUsuario);
        String e=estado.toUpperCase(Locale.ROOT);
        if(!Set.of("PENDIENTE","APROBADO","RECHAZADO","BAJA").contains(e)) throw new Error(400,"Estado de contenido no válido.");
        List<Map<String,Object>> items=db.query("SELECT c.id_contenido,c.tipo_contenido,c.estado,c.titulo FROM CONTENIDO c WHERE c.estado=? ORDER BY c.tipo_contenido,c.id_contenido",(rs,n)->{
            Map<String,Object> m=new LinkedHashMap<>(); m.put("id",rs.getInt("id_contenido")); m.put("tipo",rs.getString("tipo_contenido")); m.put("estado",rs.getString("estado")); m.put("titulo",rs.getString("titulo")); return m;
        },e);
        return Map.of("ok",true,"contenido",items);
    }
    private String tituloContenido(String tipo,int id) {
        try {
            if("PALABRA".equalsIgnoreCase(tipo)) { List<String> x=db.query("SELECT palabra FROM PALABRA WHERE id_palabra=?",(r,n)->r.getString(1),id); if(!x.isEmpty()) return x.get(0); }
            if("CUENTO".equalsIgnoreCase(tipo)) { List<String> x=db.query("SELECT sinopsis FROM CUENTO WHERE id_cuento=?",(r,n)->r.getString(1),id); if(!x.isEmpty()) return x.get(0); }
        } catch(Exception ignored) { }
        return tipo+" #"+id;
    }
    public Map<String,Object> detalle(int idUsuario,int idContenido,String tipo) {
        psicopedagogo(idUsuario); String t=tipo.toUpperCase(Locale.ROOT);
        Map<String,Object> m=new LinkedHashMap<>(); m.put("ok",true);m.put("id",idContenido);m.put("tipo",t);
        if("PALABRA".equals(t)) {
            List<Map<String,Object>> rows=db.query("SELECT palabra,significado,frase_ejemplo,url_imagen,url_audio,nivel FROM PALABRA WHERE id_palabra=?",(rs,n)->{
                Map<String,Object> x=new LinkedHashMap<>();x.put("titulo",rs.getString("palabra"));x.put("significado",rs.getString("significado"));x.put("frase",rs.getString("frase_ejemplo"));x.put("imagen",rs.getString("url_imagen"));x.put("audio",rs.getString("url_audio"));x.put("nivel",rs.getInt("nivel"));return x;
            },idContenido); if(rows.isEmpty())throw new Error(404,"No se encontró la palabra.");m.put("detalle",rows.get(0));
        } else if("CUENTO".equals(t)) {
            List<Map<String,Object>> rows=db.query("SELECT sinopsis,url_portada,url_audio,nivel FROM CUENTO WHERE id_cuento=?",(rs,n)->{
                Map<String,Object> x=new LinkedHashMap<>();x.put("sinopsis",rs.getString("sinopsis"));x.put("portada",rs.getString("url_portada"));x.put("audio",rs.getString("url_audio"));x.put("nivel",rs.getInt("nivel"));return x;
            },idContenido); if(rows.isEmpty())throw new Error(404,"No se encontró el cuento.");m.put("detalle",rows.get(0));
        } else { m.put("detalle",Map.of("mensaje","Vista previa no disponible para este tipo de contenido.","id",idContenido,"tipo",t)); }
        return m;
    }

    @Transactional
    public Map<String,Object> revisar(Map<String,Object> b) {
        int idUsuario=entero(b.get("idUsuario")); psicopedagogo(idUsuario);
        int idContenido=entero(b.get("idContenido")); String accion=texto(b.get("accion")).toUpperCase(Locale.ROOT); String comentario=texto(b.get("comentario"));
        if(idContenido<=0) throw new Error(400,"Selecciona un contenido válido.");
        if(!Set.of("APROBAR","RECHAZAR").contains(accion)) throw new Error(400,"La acción debe ser APROBAR o RECHAZAR.");
        if("RECHAZAR".equals(accion)&&comentario.isBlank()) throw new Error(400,"Escribe el motivo del rechazo.");
        if("APROBAR".equals(accion)) {
            if(!Boolean.TRUE.equals(b.get("nivelDificultad")) || !Boolean.TRUE.equals(b.get("lenguajeApropiado")) || !Boolean.TRUE.equals(b.get("objetivoAprendizaje"))) throw new Error(400,"Completa los tres criterios de la checklist pedagógica.");
        }
        String estado="APROBAR".equals(accion)?"APROBADO":"RECHAZADO";
        int n=db.update("UPDATE CONTENIDO SET estado=?, fecha_aprobacion=CASE WHEN ?='APROBADO' THEN SYSDATETIME() ELSE NULL END WHERE id_contenido=? AND estado='PENDIENTE'",estado,estado,idContenido);
        if(n==0) throw new Error(409,"El contenido ya fue revisado o no está pendiente.");
        db.update("INSERT INTO REVISION_CONTENIDO(id_contenido,id_psicopedagogo,accion,chk_dificultad,chk_lenguaje,chk_objetivo,comentario,fecha) VALUES(?,?,?,?,?,?,?,SYSDATETIME())",idContenido,idUsuario,accion,Boolean.TRUE.equals(b.get("nivelDificultad"))?1:0,Boolean.TRUE.equals(b.get("lenguajeApropiado"))?1:0,Boolean.TRUE.equals(b.get("objetivoAprendizaje"))?1:0,comentario);
        return Map.of("ok",true,"mensaje","Revisión registrada.","estado",estado);
    }
    @Transactional
    public Map<String,Object> darDeBaja(Map<String,Object> b) {
        int idUsuario=entero(b.get("idUsuario")); psicopedagogo(idUsuario); int id=entero(b.get("idContenido")); String comentario=texto(b.get("comentario"));
        int n=db.update("UPDATE CONTENIDO SET estado='BAJA' WHERE id_contenido=? AND estado='APROBADO'",id);
        if(n==0) throw new Error(409,"El contenido no está activo o ya fue dado de baja.");
        db.update("INSERT INTO REVISION_CONTENIDO(id_contenido,id_psicopedagogo,accion,chk_dificultad,chk_lenguaje,chk_objetivo,comentario,fecha) VALUES(?,?,'BAJA',0,0,0,?,SYSDATETIME())",id,idUsuario,comentario);
        return Map.of("ok",true,"mensaje","Contenido retirado de la aplicación.");
    }
    public Map<String,Object> historial(int idUsuario) {
        psicopedagogo(idUsuario);
        List<Map<String,Object>> rows=db.query("SELECT TOP 200 r.id_revision,r.id_contenido,c.tipo_contenido,r.accion,r.comentario,r.fecha,u.nombre FROM REVISION_CONTENIDO r JOIN CONTENIDO c ON c.id_contenido=r.id_contenido JOIN USUARIO u ON u.id_usuario=r.id_psicopedagogo ORDER BY r.fecha DESC",(rs,n)->{
            Map<String,Object> m=new LinkedHashMap<>(); m.put("id",rs.getInt("id_revision"));m.put("idContenido",rs.getInt("id_contenido"));m.put("tipo",rs.getString("tipo_contenido"));m.put("accion",rs.getString("accion"));m.put("comentario",rs.getString("comentario"));m.put("fecha",rs.getTimestamp("fecha").toString());m.put("responsable",rs.getString("nombre"));return m;
        });
        return Map.of("ok",true,"historial",rows);
    }
}
