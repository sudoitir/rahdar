package io.github.sudoitir.rahdar.kernel.gate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

class ApprovalProviderRegistryTest {

    @Test
    void whenThePluginsCannotBeReadNobodyIsTakenToDecideAndTheBuiltInProviderIsNotAskedInstead() {
        JdbcTemplate down = mock(JdbcTemplate.class, call -> {
            throw new DataAccessResourceFailureException("connection refused");
        });
        ObjectProvider<BuiltInApprovalProvider> builtIn = mock();
        ApprovalProviderRegistry providers = new ApprovalProviderRegistry(down, builtIn);

        assertThatThrownBy(providers::armed)
                .isInstanceOf(ApprovalUnavailableException.class)
                .hasMessageNotContaining("connection refused");
        assertThatThrownBy(providers::enforcedApproverPermission)
                .isInstanceOf(DataAccessResourceFailureException.class);

        verifyNoInteractions(builtIn);
    }
}
