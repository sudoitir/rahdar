package io.github.sudoitir.rahdar.kernel.approval.web;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.approval.TooManyHeldOperationsException;
import io.github.sudoitir.rahdar.kernel.approval.VoteRefusedException;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyInvalidException;
import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.ApproverQuorumException;
import io.github.sudoitir.rahdar.kernel.gate.GateContext;
import io.github.sudoitir.rahdar.kernel.gate.HeldOutcome;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeniedException;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import java.net.URI;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * How the approval gate answers over HTTP, whichever endpoint reached it (ADR-0179): held is {@code 202} naming the
 * held operation, denied {@code 403 operation-denied}, an unavailable provider {@code 503 approval-unavailable}, a
 * missing reason {@code 422 approval-reason-required}, and too many open requests {@code 429}.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GateProblemAdvice {

    @ExceptionHandler(OperationHeldException.class)
    ResponseEntity<HeldOutcome> onHeld(OperationHeldException e) {
        return ResponseEntity.accepted()
                .header(GateContext.HELD_HEADER, e.heldId().toString())
                .location(URI.create(e.link()))
                .body(HeldOutcome.of(e));
    }

    @ExceptionHandler(OperationDeniedException.class)
    ProblemDetail onDenied(OperationDeniedException e) {
        return Problems.of(ApprovalProblems.OPERATION_DENIED, e.getMessage());
    }

    @ExceptionHandler(ApprovalUnavailableException.class)
    ProblemDetail onUnavailable(ApprovalUnavailableException e) {
        return Problems.of(ApprovalProblems.APPROVAL_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(ApproverQuorumException.class)
    ProblemDetail onQuorum(ApproverQuorumException e) {
        return Problems.of(ApprovalProblems.APPROVER_QUORUM, e.getMessage());
    }

    /** A policy that is not acceptable names each field, like any invalid form. */
    @ExceptionHandler(PolicyInvalidException.class)
    ProblemDetail onInvalidPolicy(PolicyInvalidException e) {
        ProblemDetail problem = Problems.of(CoreProblems.VALIDATION, "One or more fields are invalid.");
        problem.setProperty(
                "errors",
                e.violations().stream()
                        .map(violation -> Map.of("field", violation.field(), "message", violation.message()))
                        .toList());
        return problem;
    }

    @ExceptionHandler(TooManyHeldOperationsException.class)
    ProblemDetail onTooMany(TooManyHeldOperationsException e) {
        return Problems.of(ApprovalProblems.TOO_MANY_HELD_OPERATIONS, e.getMessage());
    }

    @ExceptionHandler(VoteRefusedException.class)
    ProblemDetail onVoteRefused(VoteRefusedException e) {
        return Problems.of(e.type(), e.getMessage());
    }
}
