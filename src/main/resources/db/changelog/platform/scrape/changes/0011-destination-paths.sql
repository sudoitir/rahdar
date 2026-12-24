--liquibase formatted sql

-- Where a system keeps destinations in namespaces, two of one name are two destinations. The key stays the name, which
-- permissions and searches use. Expand only: the previous release ignores the column and keeps what is in it.

--changeset rahdar:platform-scrape-0011-destination-paths
ALTER TABLE destination_name ADD COLUMN paths text[];

COMMENT ON COLUMN destination_name.paths IS 'The full paths the name was listed under, as ids show them; null where the name is the whole path.';

--rollback ALTER TABLE destination_name DROP COLUMN paths;
