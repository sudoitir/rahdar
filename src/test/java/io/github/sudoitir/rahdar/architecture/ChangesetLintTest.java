package io.github.sudoitir.rahdar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Every changeset after the baseline is a rolling change (ADR-0254): the previous release keeps running
 * against the schema it leaves. The rules are {@link ChangesetLint}; this test applies them to Rahdar's
 * changelog and to the plugin template's, and checks the rules against good and bad changesets.
 */
class ChangesetLintTest {

    private static final List<Path> ROOTS = List.of(
            Path.of("src/main/resources/db/changelog"),
            Path.of("examples/plugin-template/src/main/resources/db/changelog"));

    private static String changeset(String options, String body) {
        return "--liquibase formatted sql\n\n--changeset rahdar:test " + options + "\n" + body + "\n";
    }

    private static List<String> lint(String body) {
        return ChangesetLint.lint(changeset("splitStatements:true", body));
    }

    @Test
    void everyChangesetAfterTheBaselineIsARollingChange() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path root : ROOTS) {
            assertThat(root).isDirectory();
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".sql"))
                        .filter(f -> f.getParent().getFileName().toString().equals("changes"))
                        .filter(f -> !f.getFileName().toString().equals("0001-baseline.sql"))
                        .sorted()
                        .toList()) {
                    ChangesetLint.lint(Files.readString(file)).forEach(v -> found.add(file + ": " + v));
                }
            }
        }
        assertThat(found).as("changeset violations").isEmpty();
    }

    @Test
    void aNewTableWithItsIndexesAndConstraintsIsClean() {
        assertThat(lint("""
                CREATE TABLE t (id bigint NOT NULL, a text NOT NULL);
                CREATE INDEX ix_t_a ON t (a);
                ALTER TABLE ONLY t ADD CONSTRAINT fk_t FOREIGN KEY (id) REFERENCES other(id);
                ALTER TABLE ONLY t ADD CONSTRAINT ck_t CHECK (a <> '');
                --rollback DROP TABLE t;
                """)).isEmpty();
    }

    @Test
    void anIndexOnAnExistingTableIsBuiltConcurrentlyOutsideATransaction() {
        assertThat(lint("CREATE INDEX ix_t_a ON t (a);\n--rollback DROP INDEX ix_t_a;"))
                .singleElement()
                .asString()
                .contains("CREATE INDEX on t without CONCURRENTLY");
        assertThat(ChangesetLint.lint(changeset(
                        "runInTransaction:false",
                        "CREATE INDEX CONCURRENTLY ix_t_a ON t (a);\n--rollback DROP INDEX ix_t_a;")))
                .isEmpty();
        assertThat(lint("CREATE INDEX CONCURRENTLY ix_t_a ON t (a);\n--rollback DROP INDEX ix_t_a;"))
                .singleElement()
                .asString()
                .contains("runInTransaction:false");
    }

    @Test
    void aConstraintOnAnExistingTableIsAddedNotValidFirst() {
        assertThat(lint("""
                ALTER TABLE ONLY t ADD CONSTRAINT fk_t FOREIGN KEY (id) REFERENCES other(id);
                ALTER TABLE ONLY t ADD CONSTRAINT ck_t CHECK (a <> '');
                --rollback ALTER TABLE t DROP CONSTRAINT fk_t;
                """)).hasSize(2);
        assertThat(lint("""
                ALTER TABLE ONLY t ADD CONSTRAINT fk_t FOREIGN KEY (id) REFERENCES other(id) NOT VALID;
                ALTER TABLE ONLY t ADD CONSTRAINT ck_t CHECK (a <> '') NOT VALID;
                --rollback ALTER TABLE t DROP CONSTRAINT fk_t;
                """)).isEmpty();
    }

    @Test
    void aKeyOnAnExistingTableUsesAnIndexBuiltConcurrently() {
        assertThat(lint("""
                ALTER TABLE ONLY t ADD CONSTRAINT uq_t UNIQUE (a);
                --rollback ALTER TABLE t DROP CONSTRAINT uq_t;
                """)).hasSize(1);
        assertThat(lint("""
                ALTER TABLE ONLY t ADD CONSTRAINT uq_t UNIQUE USING INDEX uq_t_idx;
                --rollback ALTER TABLE t DROP CONSTRAINT uq_t;
                """)).isEmpty();
    }

    @Test
    void setNotNullNeedsAnEarlierValidatedCheck() {
        String bad = lint("ALTER TABLE t ALTER COLUMN a SET NOT NULL;\n--rollback SELECT 1;")
                .toString();
        assertThat(bad).contains("SET NOT NULL on t.a");

        String sql = "--liquibase formatted sql\n"
                + "--changeset rahdar:one\n"
                + "ALTER TABLE t ADD CONSTRAINT ck_a CHECK (a IS NOT NULL) NOT VALID;\n--rollback SELECT 1;\n"
                + "--changeset rahdar:two\n"
                + "ALTER TABLE t VALIDATE CONSTRAINT ck_a;\n--rollback SELECT 1;\n"
                + "--changeset rahdar:three\n"
                + "ALTER TABLE t ALTER COLUMN a SET NOT NULL;\n--rollback SELECT 1;\n";
        assertThat(ChangesetLint.lint(sql)).isEmpty();
    }

    @Test
    void aNotNullColumnAddedToAnExistingTableHasADefault() {
        assertThat(lint("ALTER TABLE t ADD COLUMN b integer NOT NULL;\n--rollback ALTER TABLE t DROP COLUMN b;"))
                .singleElement()
                .asString()
                .contains("ADD COLUMN t.b NOT NULL without DEFAULT");
        assertThat(lint("""
                ALTER TABLE t ADD COLUMN b integer NOT NULL DEFAULT 0, ADD COLUMN c numeric(10,2) NULL;
                --rollback ALTER TABLE t DROP COLUMN b, DROP COLUMN c;
                """)).isEmpty();
        assertThat(lint("ALTER TABLE t ADD COLUMN c numeric(10,2) NOT NULL, ADD COLUMN d text DEFAULT 'x' NOT NULL;"
                        + "\n--rollback SELECT 1;"))
                .singleElement()
                .asString()
                .contains("t.c");
    }

    @Test
    void aContractingChangeNamesTheReleaseThatStoppedUsingIt() {
        for (String statement : List.of(
                "ALTER TABLE t DROP COLUMN a;",
                "DROP TABLE t;",
                "ALTER TABLE t RENAME COLUMN a TO b;",
                "ALTER TABLE t RENAME TO u;",
                "ALTER TABLE t ALTER COLUMN a TYPE bigint;",
                "ALTER TABLE t ALTER COLUMN a SET DATA TYPE bigint;")) {
            assertThat(lint(statement + "\n--rollback SELECT 1;"))
                    .as(statement)
                    .singleElement()
                    .asString()
                    .contains("-- contract:");
            assertThat(lint("-- contract: 2027.03.0\n" + statement + "\n--rollback SELECT 1;"))
                    .as(statement)
                    .isEmpty();
        }
    }

    @Test
    void aChangesetWithoutARollbackIsRefused() {
        assertThat(lint("ALTER TABLE t ADD COLUMN b integer;"))
                .singleElement()
                .asString()
                .contains("has no --rollback");
    }

    @Test
    void aRollbackThatDropsDoesNotCountAsContracting() {
        assertThat(lint("ALTER TABLE t ADD COLUMN b integer;\n--rollback ALTER TABLE t DROP COLUMN b;"))
                .isEmpty();
    }
}
