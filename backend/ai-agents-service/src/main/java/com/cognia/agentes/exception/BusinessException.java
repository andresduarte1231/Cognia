package com.cognia.agentes.exception;

import dev.langchain4j.exception.ToolErrorVisibleToLlm;

/** Error de negocio con mensaje pensado para personas y para la IA (puede verlo el LLM si ocurre dentro de una herramienta). */
public class BusinessException extends RuntimeException implements ToolErrorVisibleToLlm {
    public BusinessException(String m) { super(m); }

    @Override
    public String messageForLlm() { return getMessage(); }
}
