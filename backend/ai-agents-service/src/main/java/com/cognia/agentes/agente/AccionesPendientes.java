package com.cognia.agentes.agente;

import com.cognia.agentes.exception.NotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Guardrail "humano en el bucle": el Asistente nunca modifica datos directamente.
 * Cada cambio queda aqui como propuesta hasta que el mismo administrador la confirme (o expire).
 */
@Component
public class AccionesPendientes {
    private static final Logger log = LoggerFactory.getLogger(AccionesPendientes.class);

    public enum Servicio { CATALOGO, PEDIDOS }

    public record Accion(String id, Long usuarioId, String tipo, String descripcion, Servicio servicio, String metodo,
                         String uri, Map<String, Object> cuerpo, Instant expira) {}

    private final Map<String, Accion> acciones = new ConcurrentHashMap<>();
    private final Duration vigencia;

    public AccionesPendientes(@Value("${cognia.ia.accion-vigencia-minutos}") int minutos) {
        this.vigencia = Duration.ofMinutes(minutos);
    }

    public Accion registrar(Long usuarioId, String tipo, String descripcion, Servicio servicio, String metodo, String uri, Map<String, Object> cuerpo) {
        Accion a = new Accion(UUID.randomUUID().toString(), usuarioId, tipo, descripcion, servicio, metodo, uri, cuerpo, Instant.now().plus(vigencia));
        acciones.put(a.id(), a);
        log.info("[MEMORIA] propuesta {} registrada tipo={} pendientes={}", a.id(), tipo, acciones.size());
        return a;
    }

    /** Retira la propuesta solo si pertenece al usuario y sigue vigente (una propuesta se ejecuta una sola vez). */
    public Accion tomar(String id, Long usuarioId) {
        Accion a = acciones.get(id);
        if (a == null || !Objects.equals(a.usuarioId(), usuarioId) || a.expira().isBefore(Instant.now())) {
            throw new NotFoundException("La propuesta no existe, ya fue usada o expiro");
        }
        if (!acciones.remove(id, a)) throw new NotFoundException("La propuesta ya fue procesada");
        log.info("[MEMORIA] propuesta {} retirada para decision humana tipo={}", id, a.tipo());
        return a;
    }

    @Scheduled(fixedDelay = 60_000)
    void limpiarExpiradas() {
        Instant now = Instant.now();
        acciones.values().removeIf(a -> a.expira().isBefore(now));
    }
}
