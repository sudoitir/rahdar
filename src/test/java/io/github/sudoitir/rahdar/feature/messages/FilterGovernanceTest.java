package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.Location;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FilterGovernanceTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ContentPolicy policy = mock(ContentPolicy.class);
    private final FilterGovernance governance = new FilterGovernance(policy);

    @BeforeEach
    void policy() {
        when(policy.classifies(any(), anyString())).thenReturn(false);
        when(policy.classifies(Location.HEADER, "key")).thenReturn(true);
        when(policy.classifies(Location.PROPERTY, "email")).thenReturn(true);
        when(policy.mayClear(any(), anyString())).thenReturn(false);
    }

    private static Predicate eq(Term term) {
        return new Predicate.Compare(term, Operator.EQ, new Literal.Str("x"));
    }

    @Test
    void aClassifiedKeyIsRefusedNamingKey() {
        assertThatThrownBy(() -> governance.guard(CLUSTER, "orders", eq(new Term.ColumnTerm(Column.KEY))))
                .isInstanceOf(FilterMaskedFieldException.class)
                .satisfies(e ->
                        assertThat(((FilterMaskedFieldException) e).field()).isEqualTo("key"));
    }

    @Test
    void aClassifiedPropertyIsRefusedNamingIt() {
        assertThatThrownBy(() -> governance.guard(CLUSTER, "orders", eq(new Term.PropertyTerm("email"))))
                .isInstanceOf(FilterMaskedFieldException.class)
                .hasMessageContaining("props.email");
    }

    @Test
    void clearAccessMayFilterOnAMaskedField() {
        when(policy.mayClear(any(), anyString())).thenReturn(true);

        assertThatCode(() -> governance.guard(CLUSTER, "orders", eq(new Term.ColumnTerm(Column.KEY))))
                .doesNotThrowAnyException();
    }

    @Test
    void anUnclassifiedFieldPasses() {
        assertThatCode(() -> governance.guard(CLUSTER, "orders", eq(new Term.ColumnTerm(Column.PARTITION))))
                .doesNotThrowAnyException();
    }
}
