--liquibase formatted sql

-- Certificates uploaded in the console, which cluster connections name like a configured SSL bundle. Expand only: the
-- previous release ignores the table, and a connection that names one of its rows is unreachable there.

--changeset rahdar:platform-clusters-0010-tls-certificate
CREATE TABLE tls_certificate (
    updated_at timestamptz NOT NULL,
    name text NOT NULL,
    authorities text,
    client_chain text,
    sealed bytea,
    id uuid DEFAULT uuidv7() NOT NULL,
    CONSTRAINT pk_tls_certificate PRIMARY KEY (id),
    CONSTRAINT uq_tls_certificate_name UNIQUE (name),
    CONSTRAINT ck_tls_certificate_holds CHECK (authorities IS NOT NULL OR client_chain IS NOT NULL),
    CONSTRAINT ck_tls_certificate_key CHECK ((client_chain IS NULL) = (sealed IS NULL))
);

COMMENT ON TABLE tls_certificate IS 'TLS material uploaded in the console, by the name cluster connections use for it.';
COMMENT ON COLUMN tls_certificate.authorities IS 'PEM: the authorities the brokers'' certificates are checked against. NULL means those Java trusts.';
COMMENT ON COLUMN tls_certificate.client_chain IS 'PEM: the certificate Rahdar shows the brokers, with its intermediates.';
COMMENT ON COLUMN tls_certificate.sealed IS 'The private key of client_chain, encrypted like every other secret.';

--rollback DROP TABLE tls_certificate;
