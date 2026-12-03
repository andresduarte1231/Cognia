package com.cognia.agentes.client;

import com.cognia.agentes.config.JwtConfig;
import com.cognia.agentes.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Herramientas de los agentes = las API REST que Cognia ya tiene (interoperabilidad por HTTP + JSON).
 * - El Vigia usa un token de servicio de solo lectura (rol EMPLEADO_VENTAS, 2 minutos).
 * - El Asistente reenvia el token del administrador, asi cada servicio aplica sus propios permisos y auditoria.
 */
@Component
public class CogniaApiClient {
    private final RestClient catalogo;
    private final RestClient pedidos;
    private final JwtEncoder encoder;

    public CogniaApiClient(@Value("${cognia.catalog-url}") String catalogUrl, @Value("${cognia.orders-url}") String ordersUrl,
                           @Value("${cognia.http-timeout-ms}") int timeout, @Value("${cognia.jwt-secret}") String secret) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(timeout);
        f.setReadTimeout(timeout);
        this.catalogo = RestClient.builder().baseUrl(catalogUrl).requestFactory(f).build();
        this.pedidos = RestClient.builder().baseUrl(ordersUrl).requestFactory(f).build();
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(JwtConfig.key(secret)));
    }

    /** Token de corta vida para el agente automatico: solo puede leer endpoints /api/admin (GET). */
    public String tokenVigia() {
        Instant now = Instant.now();
        JwtClaimsSet c = JwtClaimsSet.builder().issuer("cognia-agentes").subject("agente-vigia").issuedAt(now)
            .expiresAt(now.plus(Duration.ofMinutes(2))).claim("rol", "EMPLEADO_VENTAS").build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), c)).getTokenValue();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CogniaApiClient.class);

    /** Percepcion de los agentes: cada lectura del entorno queda en el log. */
    public JsonNode getCatalogo(String token, String uri) {
        log.info("[PERCEPCION] GET catalogo {}", uri);
        return get(catalogo, token, uri);
    }

    public JsonNode getPedidos(String token, String uri) {
        log.info("[PERCEPCION] GET pedidos {}", uri);
        return get(pedidos, token, uri);
    }

    public JsonNode patchCatalogo(String token, String uri, Map<String, Object> body) {
        return ejecutar(() -> catalogo.patch().uri(uri).headers(h -> headers(h, token)).body(body).retrieve().body(JsonNode.class));
    }

    public JsonNode postCatalogo(String token, String uri, Map<String, Object> body) {
        return ejecutar(() -> catalogo.post().uri(uri).headers(h -> headers(h, token)).body(body).retrieve().body(JsonNode.class));
    }

    public JsonNode patchPedidos(String token, String uri, Map<String, Object> body) {
        return ejecutar(() -> pedidos.patch().uri(uri).headers(h -> headers(h, token)).body(body).retrieve().body(JsonNode.class));
    }

    private JsonNode get(RestClient c, String token, String uri) {
        return ejecutar(() -> c.get().uri(uri).headers(h -> headers(h, token)).retrieve().body(JsonNode.class));
    }

    private void headers(org.springframework.http.HttpHeaders h, String token) {
        h.setBearerAuth(token);
        String corr = MDC.get("correlationId");
        if (corr != null) h.set("X-Correlation-Id", corr);
    }

    private JsonNode ejecutar(java.util.function.Supplier<JsonNode> call) {
        try {
            return call.get();
        } catch (RestClientResponseException e) {
            String msg = "El servicio respondio " + e.getStatusCode().value();
            try {
                JsonNode n = new com.fasterxml.jackson.databind.ObjectMapper().readTree(e.getResponseBodyAsString());
                if (n.hasNonNull("mensaje")) msg = n.get("mensaje").asText();
            } catch (Exception ignored) { /* cuerpo no JSON */ }
            throw new BusinessException(msg);
        } catch (RestClientException e) {
            throw new BusinessException("No fue posible comunicarse con el servicio de Cognia");
        }
    }
}
