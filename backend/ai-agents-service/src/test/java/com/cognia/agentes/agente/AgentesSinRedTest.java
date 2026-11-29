package com.cognia.agentes.agente;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cognia.agentes.exception.NotFoundException;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pruebas sin red ni API key: un modelo simulado ejerce el ciclo ReAct (pedir herramienta -> observar -> responder). */
class AgentesSinRedTest {

    public static class Herramienta {
        int llamadas = 0;

        @dev.langchain4j.agent.tool.Tool("Devuelve las alertas de inventario")
        public String alertas() {
            llamadas++;
            return "[{\"id\":7,\"nombre\":\"Cafe\",\"existencias\":1,\"inventarioMinimo\":5}]";
        }
    }

    /** Modelo falso: primero pide la herramienta y, cuando ve su resultado, responde con el texto observado. */
    static class ModeloSimulado implements ChatModel {
        @Override
        public ChatResponse doChat(ChatRequest request) {
            List<ChatMessage> msgs = request.messages();
            ChatMessage ultimo = msgs.get(msgs.size() - 1);
            if (ultimo instanceof ToolExecutionResultMessage r) {
                return ChatResponse.builder().aiMessage(AiMessage.from("Informe: reabastecer " + r.text())).build();
            }
            assertThat(request.toolSpecifications()).extracting("name").contains("alertas");
            return ChatResponse.builder().aiMessage(AiMessage.from(
                ToolExecutionRequest.builder().id("1").name("alertas").arguments("{}").build())).build();
        }
    }

    @Test
    void cicloReactLlamaHerramientaYResponde() {
        Herramienta h = new Herramienta();
        VigiaService.VigiaAgente agente = AiServices.builder(VigiaService.VigiaAgente.class)
            .chatModel(new ModeloSimulado()).tools(h).build();

        String r = agente.analizar("genera el informe");

        assertThat(h.llamadas).isEqualTo(1);
        assertThat(r).contains("Cafe");
    }

    @Test
    void propuestaSoloLaConfirmaSuDuenoYUnaVez() {
        AccionesPendientes p = new AccionesPendientes(15);
        var a = p.registrar(1L, "CAMBIAR_PRECIO", "desc", AccionesPendientes.Servicio.CATALOGO, "PATCH", "/x", Map.of());

        assertThatThrownBy(() -> p.tomar(a.id(), 2L)).isInstanceOf(NotFoundException.class);
        assertThat(p.tomar(a.id(), 1L).id()).isEqualTo(a.id());
        assertThatThrownBy(() -> p.tomar(a.id(), 1L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void mensajeSeguroOcultaLaClave() {
        String m = VigiaService.mensajeSeguro(new RuntimeException("fallo en https://x/v1?key=ABC123 timeout"));
        assertThat(m).doesNotContain("ABC123").contains("key=***");
    }
}
