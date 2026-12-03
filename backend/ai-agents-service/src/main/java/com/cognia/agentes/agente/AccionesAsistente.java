package com.cognia.agentes.agente;

import com.cognia.agentes.agente.AccionesPendientes.Accion;
import com.cognia.agentes.agente.AccionesPendientes.Servicio;
import com.cognia.agentes.client.CogniaApiClient;
import com.cognia.agentes.entity.InformeAgente;
import com.cognia.agentes.exception.BusinessException;
import com.cognia.agentes.repository.InformeRepository;
import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Herramientas exclusivas del AGENTE 2 (Asistente). Se crea una instancia por peticion con el token del administrador.
 * - Conexion con el Agente 1: leer su ultimo informe y pedirle un analisis nuevo.
 * - Acciones: SOLO proponen cambios; el administrador debe confirmarlos en pantalla (guardrail).
 */
public class AccionesAsistente {
    private boolean intento;
    private final CogniaApiClient api;
    private final String token;
    private final Long usuarioId;
    private final AccionesPendientes pendientes;
    private final InformeRepository informes;
    private final VigiaService vigia;
    private final List<Accion> propuestas = new ArrayList<>();

    public AccionesAsistente(CogniaApiClient api, String token, Long usuarioId, AccionesPendientes pendientes,
                             InformeRepository informes, VigiaService vigia) {
        this.api = api;
        this.token = token;
        this.usuarioId = usuarioId;
        this.pendientes = pendientes;
        this.informes = informes;
        this.vigia = vigia;
    }

    public List<Accion> propuestas() { return propuestas; }

    /** Retira sin aplicar las propuestas de este mensaje y reinicia el registro de intentos. */
    public void descartarPropuestas() {
        for (Accion a : propuestas) {
            try {
                pendientes.tomar(a.id(), usuarioId);
            } catch (RuntimeException yaRetirada) {
                // ya no estaba pendiente
            }
        }
        propuestas.clear();
        intento = false;
    }

    // ---------- Conexion con el agente Vigia ----------

    @Tool("Lee el ultimo informe del agente Vigia (analisis automatico de inventario y ventas con recomendaciones numeradas)")
    public String ultimoInformeVigia() {
        return informes.findFirstByResultadoOrderByIdDesc("EXITOSO")
            .map(i -> "Informe #" + i.getId() + " generado " + i.getCreadoEn() + " (" + i.getOrigen() + "):\n" + i.getContenido())
            .orElse("Todavia no hay informes del Vigia. Puedes pedirle uno con la herramienta ejecutarVigiaAhora.");
    }

    @Tool("Pide al agente Vigia que analice AHORA el inventario y las ventas y genere un informe nuevo (tarda unos segundos)")
    public String ejecutarVigiaAhora() {
        InformeAgente i = vigia.ejecutar("MANUAL", usuarioId);
        return "Informe #" + i.getId() + " (" + i.getResultado() + "):\n" + i.getContenido();
    }

    // ---------- Acciones que requieren confirmacion humana ----------

    @Tool("PROPONE cambiar el precio de venta de un producto. Si el nuevo precio es menor, el precio actual queda como 'precio anterior' (promocion). No se aplica hasta que el administrador confirme")
    public String proponerCambioPrecio(@P("id o nombre del producto (por ejemplo 12 o Arroz blanco 1kg)") String producto, @P("nuevo precio en pesos, mayor que 0") double nuevoPrecio,
                                       @P("motivo breve") String motivo) {
        intento = true;
        JsonNode p = producto(producto);
        long productoId = p.path("id").asLong();
        BigDecimal actual = p.path("precio").decimalValue();
        BigDecimal nuevo = BigDecimal.valueOf(nuevoPrecio).setScale(2, RoundingMode.HALF_UP);
        if (nuevo.signum() <= 0) throw new BusinessException("El precio debe ser mayor que 0");
        if (actual.signum() > 0 && (nuevo.compareTo(actual.multiply(BigDecimal.valueOf(0.3))) < 0 || nuevo.compareTo(actual.multiply(BigDecimal.valueOf(3))) > 0)) {
            throw new BusinessException("Cambio de precio fuera del rango permitido (entre 30 % y 300 % del precio actual)");
        }
        Map<String, Object> body = new HashMap<>();
        body.put("precio", nuevo);
        if (nuevo.compareTo(actual) < 0) body.put("precioAnterior", actual);
        String desc = "Cambiar precio de \"" + p.path("nombre").asText() + "\" [producto " + productoId + "] de $" + actual.toPlainString()
            + " a $" + nuevo.toPlainString() + ". Motivo: " + motivo;
        return proponer("CAMBIAR_PRECIO", desc, Servicio.CATALOGO, "PATCH", "/api/admin/productos/" + productoId + "/precio", body);
    }

    @Tool("PROPONE cambiar el estado de un producto a ACTIVO, INACTIVO o AGOTADO. No se aplica hasta que el administrador confirme")
    public String proponerCambioEstadoProducto(@P("id o nombre del producto (por ejemplo 12 o Arroz blanco 1kg)") String producto, @P("ACTIVO, INACTIVO o AGOTADO") String estado,
                                               @P("motivo breve") String motivo) {
        intento = true;
        String e = estado == null ? "" : estado.trim().toUpperCase();
        if (!e.matches("ACTIVO|INACTIVO|AGOTADO")) throw new BusinessException("Estado de producto no valido: " + estado);
        JsonNode p = producto(producto);
        long productoId = p.path("id").asLong();
        String desc = "Cambiar estado de \"" + p.path("nombre").asText() + "\" [producto " + productoId + "] de "
            + p.path("estado").asText() + " a " + e + ". Motivo: " + motivo;
        return proponer("CAMBIAR_ESTADO_PRODUCTO", desc, Servicio.CATALOGO, "PATCH", "/api/admin/productos/" + productoId + "/estado", Map.of("estado", e));
    }

    @Tool("PROPONE registrar una ENTRADA de inventario (reabastecimiento) sumando unidades a un producto. No se aplica hasta que el administrador confirme")
    public String proponerEntradaInventario(@P("id o nombre del producto (por ejemplo 12 o Arroz blanco 1kg)") String producto, @P("unidades a sumar, entre 1 y 10000") int cantidad,
                                            @P("motivo breve, p. ej. compra a proveedor") String motivo) {
        intento = true;
        if (cantidad < 1 || cantidad > 10_000) throw new BusinessException("La cantidad debe estar entre 1 y 10000");
        JsonNode p = producto(producto);
        long productoId = p.path("id").asLong();
        String m = (motivo == null || motivo.isBlank() ? "Reabastecimiento sugerido por IA" : motivo.trim());
        m = m.length() > 150 ? m.substring(0, 150) : m;
        String desc = "Sumar " + cantidad + " unidades a \"" + p.path("nombre").asText() + "\" [producto " + productoId + "] (existencias actuales: "
            + p.path("existencias").asInt() + "). Motivo: " + m;
        return proponer("ENTRADA_INVENTARIO", desc, Servicio.CATALOGO, "POST", "/api/admin/inventario/movimientos",
            Map.of("productoId", productoId, "tipo", "ENTRADA", "cantidad", cantidad, "motivo", m + " (Asistente IA)"));
    }

    @Tool("PROPONE cambiar el estado de un pedido (por ejemplo CONFIRMADO, EN_PREPARACION, CANCELADO). No se aplica hasta que el administrador confirme")
    public String proponerCambioEstadoPedido(@P("id numerico del pedido") long pedidoId, @P("nuevo estado") String estado, @P("motivo breve") String motivo) {
        intento = true;
        String e = estado == null ? "" : estado.trim().toUpperCase();
        if (!e.matches("CONFIRMADO|EN_PREPARACION|LISTO_PARA_RECOGIDA|EN_CAMINO|ENTREGADO|CANCELADO")) {
            throw new BusinessException("Estado de pedido no valido: " + estado);
        }
        JsonNode p = api.getPedidos(token, "/api/admin/pedidos/" + pedidoId);
        String desc = "Cambiar pedido " + p.path("numeroPedido").asText() + " [pedido " + pedidoId + "] de " + p.path("estado").asText()
            + " a " + e + ". Motivo: " + motivo;
        return proponer("CAMBIAR_ESTADO_PEDIDO", desc, Servicio.PEDIDOS, "PATCH", "/api/admin/pedidos/" + pedidoId + "/estado", Map.of("estado", e));
    }

    /** true si el modelo llamo alguna herramienta "proponer" en este mensaje (aunque haya sido rechazada). */
    public boolean huboIntentoDePropuesta() { return intento; }

    /** Acepta id o nombre: asi el modelo no necesita buscar el id antes de proponer (clave para modelos locales pequenos). */
    private JsonNode producto(String ref) {
        String r = ref == null ? "" : ref.trim().replaceFirst("(?i)^(producto|id)\\s*#?\\s*", "");
        if (r.isEmpty()) throw new BusinessException("Indica el id o el nombre del producto");
        if (r.matches("\\d{1,10}")) return api.getCatalogo(token, "/api/admin/productos/" + r);
        JsonNode lista = api.getCatalogo(token, "/api/admin/productos?tamano=20&q="
            + java.net.URLEncoder.encode(r, java.nio.charset.StandardCharsets.UTF_8)).path("contenido");
        for (JsonNode n : lista) {
            if (n.path("nombre").asText().equalsIgnoreCase(r)) return n;
        }
        if (lista.size() == 1) return lista.get(0);
        if (lista.isEmpty()) throw new BusinessException("No existe un producto que coincida con \"" + r + "\"");
        StringBuilder sb = new StringBuilder("Hay varios productos que coinciden; pregunta al usuario cual: ");
        for (JsonNode n : lista) sb.append("[").append(n.path("id").asLong()).append("] ").append(n.path("nombre").asText()).append("; ");
        throw new BusinessException(sb.toString());
    }

    private String proponer(String tipo, String desc, Servicio s, String metodo, String uri, Map<String, Object> body) {
        if (propuestas.size() >= 5) throw new BusinessException("Maximo 5 propuestas por mensaje");
        Accion a = pendientes.registrar(usuarioId, tipo, desc, s, metodo, uri, body);
        propuestas.add(a);
        return "Propuesta registrada (pendiente de confirmacion del administrador): " + desc;
    }
}
