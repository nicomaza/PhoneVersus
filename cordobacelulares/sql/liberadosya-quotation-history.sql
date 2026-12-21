-- Ejecutar en PostgreSQL antes de desplegar el historial de cotizaciones.
-- Es idempotente y no modifica tablas existentes del sistema.

CREATE TABLE IF NOT EXISTS liberadosya_quotation_observation (
    id BIGSERIAL PRIMARY KEY,
    observed_at TIMESTAMPTZ NOT NULL,
    dolar_billete NUMERIC(19,4) NOT NULL,
    usdt NUMERIC(19,4) NOT NULL,
    dolar_billete_origin VARCHAR(20) NOT NULL,
    usdt_origin VARCHAR(20) NOT NULL,
    dolar_billete_sample_count INTEGER NOT NULL,
    usdt_sample_count INTEGER NOT NULL,
    source_identifier VARCHAR(64) NOT NULL,
    source_url VARCHAR(1000),
    update_status VARCHAR(20) NOT NULL,
    last_valid_at TIMESTAMPTZ NOT NULL,
    observation_key VARCHAR(64) NOT NULL,
    CONSTRAINT uk_ly_quotation_observation_key UNIQUE (observation_key),
    CONSTRAINT ck_ly_quotation_values_positive CHECK (dolar_billete > 0 AND usdt > 0),
    CONSTRAINT ck_ly_quotation_sample_counts CHECK (
        dolar_billete_sample_count >= 0 AND usdt_sample_count >= 0
    )
);

CREATE TABLE IF NOT EXISTS liberadosya_quotation_change (
    id BIGSERIAL PRIMARY KEY,
    observation_id BIGINT NOT NULL,
    quotation_type VARCHAR(30) NOT NULL,
    previous_value NUMERIC(19,4) NOT NULL,
    new_value NUMERIC(19,4) NOT NULL,
    difference_ars NUMERIC(19,4) NOT NULL,
    variation_percent NUMERIC(19,6) NOT NULL,
    first_detected_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_ly_quotation_change_observation
        FOREIGN KEY (observation_id) REFERENCES liberadosya_quotation_observation(id) ON DELETE CASCADE,
    CONSTRAINT uk_ly_quotation_change_observation_type UNIQUE (observation_id, quotation_type)
);

CREATE TABLE IF NOT EXISTS liberadosya_quotation_diagnostic (
    id BIGSERIAL PRIMARY KEY,
    attempted_at TIMESTAMPTZ NOT NULL,
    failure_stage VARCHAR(30) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    exception_type VARCHAR(200) NOT NULL,
    source_identifier VARCHAR(64),
    last_valid_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_ly_quotation_observed_at
    ON liberadosya_quotation_observation (observed_at DESC);
CREATE INDEX IF NOT EXISTS idx_ly_quotation_change_detected_at
    ON liberadosya_quotation_change (first_detected_at DESC);
CREATE INDEX IF NOT EXISTS idx_ly_quotation_diagnostic_attempted_at
    ON liberadosya_quotation_diagnostic (attempted_at DESC);
