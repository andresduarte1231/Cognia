-- Copia de database/migrations/002_informes_agente.sql: el servicio la ejecuta al arrancar (idempotente) para que Render no requiera migracion manual
CREATE TABLE IF NOT EXISTS informes_agente (
  id BIGINT(20) UNSIGNED NOT NULL AUTO_INCREMENT,
  agente VARCHAR(40) NOT NULL,
  origen VARCHAR(20) NOT NULL,
  resultado VARCHAR(20) NOT NULL,
  contenido TEXT NOT NULL,
  duracion_ms BIGINT(20) NULL,
  solicitado_por BIGINT(20) UNSIGNED NULL,
  creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_informes_agente_fecha (agente, creado_en)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
