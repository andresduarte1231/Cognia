package com.cognia.agentes.agente;

import com.cognia.agentes.client.CogniaApiClient;
import com.cognia.agentes.config.IaConfig;
import com.cognia.agentes.entity.InformeAgente;
import com.cognia.agentes.exception.BusinessException;
import com.cognia.agentes.repository.InformeRepository;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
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
 * Se dispara solo con un cron (orquestador de flujo programado). Con el ciclo ReAct decide que herramientas
 * de consulta usar, analiza los datos y guarda un informe con recomendaciones que luego lee el Asistente.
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
            Usa SIEMPRE las herramientas para obtener datos reales; nunca inventes cifras, productos ni ids.
            Revisa como minimo: existencias bajas, resumen de inventario, mas vendidos de los ultimos 30 dias,
            ventas de los ultimos 14 dias y pedidos en estado PENDIENTE.
            Responde en espanol, en Markdown, con exactamente estas secciones:
            ## Resumen
            (2 a 4 lineas con la situacion general)
            ## Alertas
            (lista; cada item con el id del producto o numero de pedido entre corchetes, p. ej. [producto 12])
            ## Recomendaciones
            (lista numerada; cada una con la accion concreta sugerida: reabastecer N unidades, descuento de X %, inactivar, revisar pedido...;
             incluye el id del producto y una justificacion corta basada en los datos)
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
            throw new BusinessException("El Vigia ya se esta ejecutando, espera a que termine");
        }
        long inicio = System.nanoTime();
        InformeAgente inf = new InformeAgente();
        inf.setAgente(NOMBRE);
        inf.setOrigen(origen);
        inf.setSolicitadoPor(solicitadoPor);
        try {
            VigiaAgente agente = AiServices.builder(VigiaAgente.class)
                .chatModel(ia.modelo())
                .tools(new ConsultasNegocio(api, api.tokenVigia()))
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .toolExecutionErrorHandler(ERRORES_HERRAMIENTAS)
                .build();
            String texto = agente.analizar("Fecha de hoy: " + LocalDate.now(ZoneId.of("America/Bogota"))
                + ". Genera el informe diario de inventario y ventas.");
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
            Timer.builder("cognia_agente_duracion").tag("agente", NOMBRE).description("Duracion de ejecucion de los agentes de IA")
                .register(metrics).record(java.time.Duration.ofMillis(ms));
            metrics.counter("cognia_agente_ejecuciones_total", "agente", NOMBRE, "origen", origen,
                "resultado", inf.getResultado() == null ? "FALLIDO" : inf.getResultado()).increment();
        }
        return informes.save(inf);
    }

    /** Mensaje de error apto para mostrar: sin trazas ni posibles fragmentos de la clave. */
    static String mensajeSeguro(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        m = m.replaceAll("key=[^&\\s\"]+", "key=***");
        return m.length() > 300 ? m.substring(0, 300) + "..." : m;
    }
}
