package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.PatternKind;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What a live tail asks before every poll, for the operator who started it. The read check is the one the search
 * itself makes ({@code QueryScopeResolver}): the cluster is visible and {@code message:read} covers every name the
 * pattern can match, through a grant, a team or a share. Both are asked as the operator was authenticated and as
 * their account stands now, so a grant withdrawn mid-tail is seen at the next poll.
 */
@Component
@RequiredArgsConstructor
public class SqlTailAccess {

    private final OperatorHandoff handoff;
    private final SqlGovernance governance;

    /** Whether {@code operator} may still read the messages {@code ast} names on the cluster. */
    public boolean mayRead(Operator operator, UUID clusterId, QueryAst ast) {
        if (!handoff.stillSees(operator, clusterId)) {
            return false;
        }
        // A regular expression cannot be shown to be covered by a team's name patterns: it needs the whole cluster.
        return ast.patternKind() == PatternKind.REGEX
                ? handoff.stillHolds(operator, clusterId, MessagePermissions.MESSAGE_READ)
                : handoff.stillHoldsOnAll(
                        operator,
                        clusterId,
                        ResourceType.SUBSCRIPTION,
                        ast.subscriptionPattern(),
                        MessagePermissions.MESSAGE_READ);
    }

    /**
     * Whether the operator may see clear values on the cluster right now: the captured principal and the account as
     * it stands both hold it. Work off the request thread has no caller, so each check runs as that operator.
     */
    public boolean mayClear(Operator operator, UUID clusterId, QueryAst ast) {
        if (!clearAs(operator, clusterId, ast)) {
            return false;
        }
        return handoff.forUser(operator.principal().userId())
                .map(live -> clearAs(live, clusterId, ast))
                .orElse(false);
    }

    private boolean clearAs(Operator operator, UUID clusterId, QueryAst ast) {
        return Boolean.TRUE.equals(
                handoff.callAs(operator, () -> governance.clearAccess(clusterId, ast.subscriptionPattern())));
    }
}
