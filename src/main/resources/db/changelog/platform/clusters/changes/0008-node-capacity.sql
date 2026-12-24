--liquibase formatted sql

-- How full each node's storage was on each day, to say when it will be full. Expand only: the previous release ignores it.

--changeset rahdar:platform-clusters-0008-node-capacity
CREATE TABLE node_capacity_day (
    day date NOT NULL,
    node_id uuid NOT NULL,
    measure text NOT NULL,
    value double precision NOT NULL,
    bound double precision NOT NULL,
    CONSTRAINT pk_node_capacity_day PRIMARY KEY (node_id, measure, day),
    CONSTRAINT fk_node_capacity_day_node FOREIGN KEY (node_id) REFERENCES broker_node(id) ON DELETE CASCADE
);

COMMENT ON TABLE node_capacity_day IS 'The reading nearest to its bound, of each day (UTC), node and storage measure.';
COMMENT ON COLUMN node_capacity_day.measure IS 'STORE_USED and DISK_USAGE rise to their bound, DISK_FREE falls to it.';
COMMENT ON COLUMN node_capacity_day.bound IS 'The broker''s own limit at that reading, in the unit of the value.';

--rollback DROP TABLE node_capacity_day;
