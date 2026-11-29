package com.cognia.agentes.agente;

import com.cognia.agentes.client.CogniaApiClient;
import com.cognia.agentes.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Herramientas de SOLO LECTURA que comparten los dos agentes (ciclo ReAct: el LLM decide cual llamar).
 * Guardrail de privacidad: a la IA solo se envian datos de negocio; nunca nombres, direcciones ni datos de clientes.
 */
public class ConsultasNegocio {
    private static final ZoneId ZONA = ZoneId.of("America/Bogota");
    private final CogniaApiClient api;
    private final String token;
    private final ObjectMapper json = new ObjectMapper();

    public ConsultasNegocio(CogniaApiClient api, String token) {
        this.api = api;
        this.token = token;
    }

    @Tool("Resumen del inventario: cantidad de productos activos, inactivos, agotados, con existencias bajas y categorias")
    public String resumenInventario() {
        return api.getCatalogo(token, "/api/admin/inventario/resumen").toString();
    }

    @Tool("Lista de productos con existencias por debajo de su inventario minimo (alertas de reabastecimiento)")
    public String productosConExistenciasBajas() {
        return productos(api.getCatalogo(token, "/api/admin/inventario/alertas")).toString();
    }

    @Tool("Busca productos del catalogo (todos los estados). Devuelve id, nombre, categoria, precio, existencias, minimo y estado")
    public String buscarProductos(@P(value = "texto a buscar en el nombre; vacio para listar los primeros 100", required = false) String texto) {
        String q = texto == null || texto.isBlank() ? "" : "&q=" + URLEncoder.encode(texto.trim(), StandardCharsets.UTF_8);
        return productos(api.getCatalogo(token, "/api/admin/productos?tamano=100" + q).path("contenido")).toString();
    }

    @Tool("Productos mas vendidos (unidades e ingresos) en los ultimos N dias")
    public String productosMasVendidos(@P("numero de dias hacia atras, entre 1 y 365") int dias) {
        return api.getPedidos(token, "/api/admin/reportes/mas-vendidos?limite=15&desde=" + desde(dias)).toString();
    }

    @Tool("Ventas confirmadas por dia (cantidad de pedidos y total) en los ultimos N dias")
    public String ventasPorDia(@P("numero de dias hacia atras, entre 1 y 365") int dias) {
        return api.getPedidos(token, "/api/admin/reportes/ventas?desde=" + desde(dias) + "&hasta=" + LocalDate.now(ZONA)).toString();
    }

    @Tool("Resumen de pedidos por estado, total de ventas confirmadas y pagos por estado")
    public String resumenPedidos() {
        return api.getPedidos(token, "/api/admin/reportes/resumen").toString();
    }

    @Tool("Pedidos en un estado dado (PENDIENTE, CONFIRMADO, EN_PREPARACION, LISTO_PARA_RECOGIDA, EN_CAMINO, ENTREGADO, CANCELADO). Sin datos personales del cliente")
    public String pedidosPorEstado(@P("estado del pedido") String estado) {
        String e = estado == null ? "" : estado.trim().toUpperCase();
        if (!e.matches("PENDIENTE|CONFIRMADO|EN_PREPARACION|LISTO_PARA_RECOGIDA|EN_CAMINO|ENTREGADO|CANCELADO")) {
            throw new BusinessException("Estado de pedido no valido: " + estado);
        }
        JsonNode page = api.getPedidos(token, "/api/admin/pedidos?tamano=50&estado=" + e);
        ArrayNode out = json.createArrayNode();
        for (JsonNode p : page.path("contenido")) {
            ObjectNode o = out.addObject();
            o.set("id", p.get("id"));
            o.set("numeroPedido", p.get("numeroPedido"));
            o.set("estado", p.get("estado"));
            o.set("metodoEntrega", p.get("metodoEntrega"));
            o.set("total", p.get("total"));
            o.set("creadoEn", p.get("creadoEn"));
            o.put("items", p.path("detalles").size());
        }
        ObjectNode r = json.createObjectNode();
        r.set("totalElementos", page.get("totalElementos"));
        r.set("pedidos", out);
        return r.toString();
    }

    private String desde(int dias) {
        int d = Math.min(Math.max(dias, 1), 365);
        return LocalDate.now(ZONA).minusDays(d).toString();
    }

    private ArrayNode productos(JsonNode lista) {
        ArrayNode out = json.createArrayNode();
        for (JsonNode p : lista) {
            ObjectNode o = out.addObject();
            for (String f : new String[] {"id", "nombre", "categoriaNombre", "precio", "precioAnterior", "existencias", "inventarioMinimo", "estado"}) {
                if (p.hasNonNull(f)) o.set(f, p.get(f));
            }
        }
        return out;
    }
}
