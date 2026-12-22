package io.github.sudoitir.rahdar.support;

/**
 * The PostgreSQL the tests run on: the newest supported major version, or the one {@code -Dpostgres.version=18} names.
 * Rahdar supports 18 and later, so a change to SQL or a changeset is worth a run on both.
 */
public final class PostgresImage {

    public static final String NAME = "postgres:" + System.getProperty("postgres.version", "19") + "-alpine";

    private PostgresImage() {}
}
