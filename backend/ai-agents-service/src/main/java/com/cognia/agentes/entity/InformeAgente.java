package com.cognia.agentes.entity;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Informe generado por el agente Vigia. Es la "memoria de largo plazo" que comparte con el Asistente. */
@Entity
@Table(name = "informes_agente")
@Getter
@Setter
public class InformeAgente {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "agente", nullable = false, length = 40)
    private String agente;
    /** AUTOMATICO (programado) o MANUAL (pedido por un administrador o por el Asistente). */
    @Column(name = "origen", nullable = false, length = 20)
    private String origen;
    /** EXITOSO o FALLIDO. */
    @Column(name = "resultado", nullable = false, length = 20)
    private String resultado;
    @Column(name = "contenido", nullable = false, columnDefinition = "text")
    private String contenido;
    @Column(name = "duracion_ms")
    private Long duracionMs;
    @Column(name = "solicitado_por")
    private Long solicitadoPor;
    @org.hibernate.annotations.Generated // la fecha la pone la BD; Hibernate la relee tras insertar para devolverla en la respuesta
    @Column(name = "creado_en", insertable = false, updatable = false)
    private Instant creadoEn;
}
