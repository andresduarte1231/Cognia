package com.cognia.agentes.agente;

import com.cognia.agentes.client.CogniaApiClient;
import com.cognia.agentes.config.IaConfig;
import com.cognia.agentes.entity.InformeAgente;
import com.cognia.agentes.exception.BusinessException;
import com.cognia.agentes.repository.InformeRepository;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * AGENTE 1 - "Vigia de Inventario y Ventas" (AUTOMATICO).
 * Se dispara solo con un cron (orquestador de flujo programado). Patron "planificar y ejecutar": el plan de consultas
 * es fijo y lo ejecuta el codigo (siempre las mismas herramientas, sin depender del modelo); despues el LLM analiza
 * esos datos reales en UNA sola llamada y redacta el informe con recomendaciones que luego lee el Asistente.
 * Asi funciona igual con un modelo local pequeno (Ollama) y gasta una sola solicitud en Gemini.
 */
@Service
public class VigiaService {
    private static final Logger log = LoggerFactory.getLogger(VigiaService.class);
    public static final String NOMBRE = "VIGIA";
    /** Guardrail: al LLM solo llegan mensajes de error escritos para el (BusinessException); el resto se reemplaza por uno generico. */
    static final ToolExecutionErrorHandler ERRORES_HERRAMIENTAS =
        ToolExecutionErrorHandler.sendGenericMessageToLlmUnlessVisibleToLlm("Error interno al consultar Cognia; no reintentes esta herramienta.");

    public interface VigiaAgente {
        @SystemMessage("""
            Eres "Vigia", el agente analista de la tienda en linea Cognia (Colombia, precios en pesos COP).
            Tu meta: revisar el estado del inventario y de las ventas y producir un informe breve y accionable para el administrador.
            Recibes los DATOS REALES consultados hoy en el sistema. Usa solo esos datos: nunca inventes cifras, productos ni ids.
            Si una seccion de datos esta vacia o dice que no hay registros, dilo asi.
            Responde en espanol, en Markdown, con exactamente estas secciones:
            ## Resumen
            (2 a 4 lineas con la situacion general)
            ## Alertas
            (lista; cada item con el id del producto o numero de pedido entre corchetes, p. ej. [producto 12])
            ## Recomendaciones
            (lista numerada; cada una con la accion concreta sugerida: reabastecer N unidades, descuento de X %, inactivar, revisar pedido...;
             incluye el id del producto y una justificacion corta basada en los datos)
            Si no hay alertas escribe "Sin alertas". Cada recomendacion debe apoyarse en un dato concreto de arriba
            (nombre o id del producto y la cifra); no recomiendes reabastecer productos que no tengan existencias bajas.
            Si las ventas son pocas, puedes sugerir promocionar los productos mas vendidos o revisar los inactivos.
            Si no hay datos suficientes, dilo claramente. Maximo 350 palabras.
            """)
        String analizar(@UserMessage String instruccion);
    }

    private final IaConfig ia;
    private final CogniaApiClient api;
    private final InformeRepository informes;
    private final MeterRegistry metrics;
    private final AtomicBoolean ejecutando = new AtomicBoolean(false);

    public VigiaService(IaConfig ia, CogniaApiClient api, InformeRepository informes, MeterRegistry metrics) {
        this.ia = ia;
        this.api = api;
        this.informes = informes;
        this.metrics = metrics;
    }

    /** Disparador automatico (por defecto 7:00 a. m. hora Colombia, configurable con VIGIA_CRON). */
    @Scheduled(cron = "${cognia.ia.vigia-cron}", zone = "${cognia.ia.vigia-zona}")
    public void ejecucionProgramada() {
        if (!ia.habilitada()) {
            log.warn("Vigia omitido: IA no configurada");
            return;
        }
        try {
            ejecutar("AUTOMATICO", null);
        } catch (Exception e) {
            log.warn("Vigia programado no pudo completarse: {}", e.getMessage());
        }
    }

    /** Ejecucion bajo demanda (boton del panel o herramienta del Asistente). */
    public InformeAgente ejecutar(String origen, Long solicitadoPor) {
        ia.modelo(); // lanza IaNoDisponibleException si falta la clave
        if (!ejecutando.compareAndSet(false, true)) {
            log.warn("[VIGIA] solicitud rechazada: ya hay una ejecucion en curso (origen={})", origen);
            throw new BusinessException("El Vigia ya se esta ejecutando, espera a que termine");
        }
        long inicio = System.nanoTime();
        InformeAgente inf = new InformeAgente();
        inf.setAgente(NOMBRE);
        inf.setOrigen(origen);
        inf.setSolicitadoPor(solicitadoPor);
        log.info("[VIGIA] inicio origen={}", origen);
        try {
            VigiaAgente agente = AiServices.builder(VigiaAgente.class).chatModel(ia.modelo()).build();
            String datos = recolectarDatos(new ConsultasNegocio(api, api.tokenVigia()));
            log.info("[VIGIA] datos percibidos ({} caracteres), enviando al modelo", datos.length());
            String texto = agente.analizar("Fecha de hoy: " + LocalDate.now(ZoneId.of("America/Bogota"))
                + ". Genera el informe diario de inventario y ventas con estos datos:\n\n"
                + datos);
            inf.setResultado("EXITOSO");
            inf.setContenido(texto == null || texto.isBlank() ? "El modelo no devolvio contenido." : texto);
        } catch (Exception e) {
            log.warn("Fallo del agente Vigia: {}", e.getClass().getSimpleName());
            inf.setResultado("FALLIDO");
            inf.setContenido("No fue posible generar el informe: " + mensajeSeguro(e));
        } finally {
            long ms = (System.nanoTime() - inicio) / 1_000_000;
            inf.setDuracionMs(ms);
            ejecutando.set(false);
            log.info("[VIGIA] fin resultado={} duracionMs={}", inf.getResultado(), ms);
            Timer.builder("cognia_agente_duracion").tag("agente", NOMBRE).description("Duracion de ejecucion de los agentes de IA")
                .register(metrics).record(java.time.Duration.ofMillis(ms));
            metrics.counter("cognia_agente_ejecuciones_total", "agente", NOMBRE, "origen", origen,
                "resultado", inf.getResultado() == null ? "FALLIDO" : inf.getResultado()).increment();
        }
        return informes.save(inf);
    }

    /** Paso "ejecutar el plan": consulta siempre los mismos datos con las herramientas de solo lectura. */
    static String recolectarDatos(ConsultasNegocio c) {
        StringBuilder sb = new StringBuilder();
        seccion(sb, "Resumen de inventario", c::resumenInventario);
        seccion(sb, "Productos con existencias bajas", c::productosConExistenciasBajas);
        seccion(sb, "Productos mas vendidos (ultimos 30 dias)", () -> c.productosMasVendidos(30));
        seccion(sb, "Ventas confirmadas por dia (ultimos 14 dias)", () -> c.ventasPorDia(14));
        seccion(sb, "Resumen de pedidos", c::resumenPedidos);
        seccion(sb, "Pedidos PENDIENTES", () -> c.pedidosPorEstado("PENDIENTE"));
        return sb.toString();
    }

    private static void seccion(StringBuilder sb, String titulo, java.util.function.Supplier<String> consulta) {
        String datos;
        try {
            datos = consulta.get();
        } catch (BusinessException e) {
            datos = "(no disponible: " + e.getMessage() + ")";
        } catch (Exception e) {
            datos = "(no disponible)";
        }
        sb.append("### ").append(titulo).append('\n').append(datos).append("\n\n");
    }

    /** Mensaje de error apto para mostrar: sin trazas ni posibles fragmentos de la clave. */
    static String mensajeSeguro(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        m = m.replaceAll("key=[^&\\s\"]+", "key=***");
        return m.length() > 300 ? m.substring(0, 300) + "..." : m;
    }
}
