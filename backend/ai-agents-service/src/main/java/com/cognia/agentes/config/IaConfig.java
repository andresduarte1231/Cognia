package com.cognia.agentes.config;

import com.cognia.agentes.exception.IaNoDisponibleException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * "Cerebro" de los agentes: modelo Gemini a traves de LangChain4j.
 * La clave se lee solo de la variable de entorno GEMINI_API_KEY; nunca se escribe en codigo ni en logs.
 * Si falta, el servicio arranca igual y los agentes responden "IA no configurada".
 */
@Component
public class IaConfig {
    private static final Logger log = LoggerFactory.getLogger(IaConfig.class);
    private final ChatModel modelo;
    private final String nombreModelo;

    public IaConfig(@Value("${cognia.ia.gemini-api-key}") String apiKey,
                    @Value("${cognia.ia.gemini-model}") String nombreModelo,
                    @Value("${cognia.ia.timeout-segundos}") int timeout) {
        this.nombreModelo = nombreModelo;
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("GEMINI_API_KEY no definida: los agentes de IA quedaran deshabilitados");
            this.modelo = null;
            return;
        }
        log.info("Agentes de IA habilitados con el modelo {}", nombreModelo);
        this.modelo = GoogleAiGeminiChatModel.builder()
            .apiKey(apiKey.trim())
            .modelName(nombreModelo)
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
        if (modelo == null) throw new IaNoDisponibleException("La IA no esta configurada: falta GEMINI_API_KEY en el servidor");
        return modelo;
    }
}
