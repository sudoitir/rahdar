--liquibase formatted sql

-- Built-in role grants for the Kafka client-quota and Kafka Connect permissions. Viewer and Operator read both;
-- Operator also changes connectors. Changing quotas stays with Administrator, whose wildcard needs no row, as
-- changing access rules does. Re-running adds nothing a role already holds.

--changeset rahdar:kernel-security-0002-kafka-quota-connector-grants
INSERT INTO role_permission (role_id, action)
SELECT r.id, g.action
FROM role r
JOIN (VALUES
    ('VIEWER', 'quota:read'),
    ('VIEWER', 'connector:read'),
    ('OPERATOR', 'quota:read'),
    ('OPERATOR', 'connector:read'),
    ('OPERATOR', 'connector:write')
) AS g(role_name, action) ON g.role_name = r.name
WHERE r.builtin
ON CONFLICT (role_id, action) DO NOTHING;

--rollback DELETE FROM role_permission WHERE action IN ('quota:read', 'connector:read', 'connector:write') AND role_id IN (SELECT id FROM role WHERE builtin AND name IN ('VIEWER', 'OPERATOR'));
