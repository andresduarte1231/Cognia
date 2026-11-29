package com.cognia.agentes.controller;

import com.cognia.agentes.agente.AsistenteService;
import com.cognia.agentes.agente.VigiaService;
import com.cognia.agentes.config.IaConfig;
import com.cognia.agentes.entity.InformeAgente;
import com.cognia.agentes.exception.NotFoundException;
import com.cognia.agentes.repository.InformeRepository;
import com.cognia.agentes.security.Actor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/agentes")
public class AgentesController {

    public record InformeDto(Long id, String agente, String origen, String resultado, String contenido, Long duracionMs, Instant creadoEn) {
        static InformeDto of(InformeAgente i) {
            return new InformeDto(i.getId(), i.getAgente(), i.getOrigen(), i.getResultado(), i.getContenido(), i.getDuracionMs(), i.getCreadoEn());
        }
    }

    public record MensajeRequest(@NotBlank @Size(max = 1000) String mensaje) {}

    public record PropuestaDto(String id, String tipo, String descripcion, Instant expira) {}

    public record ChatDto(String respuesta, List<PropuestaDto> propuestas) {}

    private final VigiaService vigia;
    private final AsistenteService asistente;
    private final InformeRepository informes;
    private final IaConfig ia;

    public AgentesController(VigiaService vigia, AsistenteService asistente, InformeRepository informes, IaConfig ia) {
        this.vigia = vigia;
        this.asistente = asistente;
        this.informes = informes;
        this.ia = ia;
    }

    @GetMapping("/estado")
    public Map<String, Object> estado() {
        return Map.of("iaHabilitada", ia.habilitada(), "modelo", ia.nombreModelo());
    }

    // ----- Agente 1: Vigia -----

    @GetMapping("/informes")
    public List<InformeDto> informes(@RequestParam(defaultValue = "10") int limite) {
        return informes.findAllByOrderByIdDesc(PageRequest.of(0, Math.min(Math.max(limite, 1), 50))).stream().map(InformeDto::of).toList();
    }

    @GetMapping("/informes/ultimo")
    public InformeDto ultimo() {
        return informes.findFirstByResultadoOrderByIdDesc("EXITOSO").map(InformeDto::of)
            .orElseThrow(() -> new NotFoundException("Todavia no hay informes del Vigia"));
    }

    @PostMapping("/vigia/ejecutar")
    public InformeDto ejecutarVigia() {
        return InformeDto.of(vigia.ejecutar("MANUAL", Actor.id()));
    }

    // ----- Agente 2: Asistente -----

    @PostMapping("/asistente/chat")
    public ChatDto chat(@Valid @RequestBody MensajeRequest r, @AuthenticationPrincipal Jwt jwt) {
        AsistenteService.Respuesta res = asistente.conversar(Actor.id(), jwt.getTokenValue(), r.mensaje());
        return new ChatDto(res.respuesta(), res.propuestas().stream()
            .map(a -> new PropuestaDto(a.id(), a.tipo(), a.descripcion(), a.expira())).toList());
    }

    @DeleteMapping("/asistente/conversacion")
    public void nuevaConversacion() {
        asistente.olvidar(Actor.id());
    }

    @PostMapping("/asistente/acciones/{id}/confirmar")
    public Map<String, Object> confirmar(@PathVariable String id, @AuthenticationPrincipal Jwt jwt) {
        return asistente.confirmar(id, Actor.id(), jwt.getTokenValue());
    }

    @PostMapping("/asistente/acciones/{id}/rechazar")
    public Map<String, String> rechazar(@PathVariable String id) {
        asistente.rechazar(id, Actor.id());
        return Map.of("estado", "RECHAZADA");
    }
}
