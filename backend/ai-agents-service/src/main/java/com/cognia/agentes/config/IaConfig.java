package com.cognia.agentes.config;

import com.cognia.agentes.exception.IaNoDisponibleException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * "Cerebro" de los agentes a traves de LangChain4j. Dos proveedores intercambiables (IA_PROVEEDOR):
 *  - ollama: modelo local en el PC (sin limites de uso ni clave). Pensado para el entorno local.
 *  - gemini: Google Gemini en la nube. La clave se lee solo de GEMINI_API_KEY; nunca se escribe en codigo ni en logs.
 * Si el proveedor no esta configurado, el servicio arranca igual y los agentes responden "IA no configurada".
 */
@Component
public class IaConfig {
    private static final Logger log = LoggerFactory.getLogger(IaConfig.class);
    private final ChatModel modelo;
    private final String nombreModelo;
    private final String motivoDeshabilitada;

    public IaConfig(@Value("${cognia.ia.proveedor}") String proveedor,
                    @Value("${cognia.ia.gemini-api-key}") String apiKey,
                    @Value("${cognia.ia.gemini-model}") String modeloGemini,
                    @Value("${cognia.ia.ollama-url}") String ollamaUrl,
                    @Value("${cognia.ia.ollama-model}") String modeloOllama,
                    @Value("${cognia.ia.ollama-contexto}") int contextoOllama,
                    @Value("${cognia.ia.timeout-segundos}") int timeout) {
        if ("ollama".equalsIgnoreCase(proveedor == null ? "" : proveedor.trim())) {
            this.nombreModelo = "ollama/" + modeloOllama;
            this.motivoDeshabilitada = null;
            log.info("Agentes de IA habilitados con Ollama local ({}) en {}", modeloOllama, ollamaUrl);
            this.modelo = OllamaChatModel.builder()
                .baseUrl(ollamaUrl)
                .modelName(modeloOllama)
                .temperature(0.2)
                .numCtx(contextoOllama) // el contexto por defecto (4096) no alcanza para instrucciones + herramientas + datos
                .numPredict(900) // guardrail: limita la longitud de cada respuesta (evita que un modelo pequeno genere sin fin)
                .timeout(Duration.ofSeconds(timeout))
                .maxRetries(1)
                .logRequests(false)
                .logResponses(false)
                .build();
            return;
        }
        this.nombreModelo = modeloGemini;
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("GEMINI_API_KEY no definida: los agentes de IA quedaran deshabilitados");
            this.modelo = null;
            this.motivoDeshabilitada = "La IA no esta configurada: falta GEMINI_API_KEY en el servidor";
            return;
        }
        this.motivoDeshabilitada = null;
        log.info("Agentes de IA habilitados con el modelo {}", modeloGemini);
        this.modelo = GoogleAiGeminiChatModel.builder()
            .apiKey(apiKey.trim())
            .modelName(modeloGemini)
            // Gemini 3 exige devolver la "thought_signature" de cada llamada a herramienta en el siguiente turno:
            // returnThinking la conserva en el AiMessage y sendThinking la reenvia (sin esto responde 400).
            .returnThinking(true)
            .sendThinking(true)
            .timeout(Duration.ofSeconds(timeout))
            .maxRetries(1)
            .logRequestsAndResponses(false) // no registrar solicitudes: evita filtrar datos del negocio en los logs
            .build();
    }

    public boolean habilitada() { return modelo != null; }

    public String nombreModelo() { return nombreModelo; }

    public ChatModel modelo() {
        if (modelo == null) throw new IaNoDisponibleException(motivoDeshabilitada);
        return modelo;
    }
}
