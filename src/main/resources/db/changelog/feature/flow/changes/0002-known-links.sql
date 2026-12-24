--liquibase formatted sql

-- What the estate map remembers of who uses what: one row per connection seen, whoever is watching. The flow_* caches
-- hold only what an open flow view sampled last. A row is rewritten by each background read, so rows are kept loose
-- for in-place updates; last_seen_at has no index for the same reason, and the daily purge scans.

--changeset rahdar:feature-flow-0002-known-links splitStatements:true
CREATE TABLE flow_known_client (
    first_seen_at timestamp with time zone NOT NULL,
    last_seen_at timestamp with time zone NOT NULL,
    kind text NOT NULL,
    application text NOT NULL,
    named_by text NOT NULL,
    destination text DEFAULT ''::text NOT NULL,
    subscription text DEFAULT ''::text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_flow_known_client PRIMARY KEY (cluster_id, kind, named_by, application, destination, subscription),
    CONSTRAINT fk_flow_known_client_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE,
    CONSTRAINT ck_flow_known_client_kind CHECK (kind IN ('PRODUCE', 'CONSUME')),
    CONSTRAINT ck_flow_known_client_named_by CHECK (named_by IN ('CLIENT_ID', 'USER', 'HOST', 'NOTHING'))
) WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.05);

COMMENT ON TABLE flow_known_client IS 'Which application was seen producing to or consuming from what, and when.';
COMMENT ON COLUMN flow_known_client.application IS 'The client''s name without the parts that change on each connection; empty when it gave none.';
COMMENT ON COLUMN flow_known_client.named_by IS 'What the application''s name was taken from.';

CREATE TABLE flow_known_route (
    first_seen_at timestamp with time zone NOT NULL,
    last_seen_at timestamp with time zone NOT NULL,
    native_kind text NOT NULL,
    name text NOT NULL,
    source text DEFAULT ''::text NOT NULL,
    target text DEFAULT ''::text NOT NULL,
    node_id uuid NOT NULL,
    cluster_id uuid NOT NULL,
    connected boolean NOT NULL,
    CONSTRAINT pk_flow_known_route PRIMARY KEY (node_id, native_kind, name, source, target),
    CONSTRAINT fk_flow_known_route_node FOREIGN KEY (node_id) REFERENCES broker_node(id) ON DELETE CASCADE,
    CONSTRAINT fk_flow_known_route_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.05);

CREATE INDEX ix_flow_known_route_cluster ON flow_known_route (cluster_id);

COMMENT ON TABLE flow_known_route IS 'Which routes and links between destinations, or to another broker, were seen, and when.';

CREATE TABLE flow_known_read (
    read_at timestamp with time zone NOT NULL,
    error_kind text,
    node_id uuid NOT NULL,
    cluster_id uuid NOT NULL,
    clients_cut boolean NOT NULL,
    CONSTRAINT pk_flow_known_read PRIMARY KEY (node_id),
    CONSTRAINT fk_flow_known_read_node FOREIGN KEY (node_id) REFERENCES broker_node(id) ON DELETE CASCADE,
    CONSTRAINT fk_flow_known_read_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 80, autovacuum_vacuum_scale_factor = 0.05);

CREATE INDEX ix_flow_known_read_cluster ON flow_known_read (cluster_id);

COMMENT ON TABLE flow_known_read IS 'The last background read of each node, so a node that was not read differs from one without clients.';
COMMENT ON COLUMN flow_known_read.clients_cut IS 'The node had more clients than one read takes, or the cluster more connections than are remembered.';

--rollback DROP TABLE flow_known_read;
--rollback DROP TABLE flow_known_route;
--rollback DROP TABLE flow_known_client;
