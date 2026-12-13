package io.github.sudoitir.rahdar.kernel.security.web;

import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.security.LoginThrottledException;
import io.github.sudoitir.rahdar.kernel.security.MfaEnrolmentRequiredException;
import io.github.sudoitir.rahdar.kernel.security.MustChangePasswordException;
import io.github.sudoitir.rahdar.kernel.security.PasswordPolicyException;
import io.github.sudoitir.rahdar.kernel.security.ReauthenticationFailedException;
import io.github.sudoitir.rahdar.kernel.security.ReauthenticationRequiredException;
import io.github.sudoitir.rahdar.kernel.security.SecondFactorInvalidException;
import io.github.sudoitir.rahdar.kernel.security.SecondFactorRequiredException;
import io.github.sudoitir.rahdar.kernel.security.SecurityProblems;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import io.github.sudoitir.rahdar.kernel.security.SignInExpiredException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Sign-in failures as problem details. First in line, so a sign-in failure keeps its own type rather than
 * the general {@code unauthenticated} that {@code ApiExceptionHandler} gives any authentication failure.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
class SessionProblemAdvice {

    @ExceptionHandler(MustChangePasswordException.class)
    ProblemDetail onMustChangePassword(MustChangePasswordException e) {
        return Problems.of(SecurityProblems.MUST_CHANGE_PASSWORD, e.getMessage());
    }

    @ExceptionHandler(MfaEnrolmentRequiredException.class)
    ProblemDetail onMfaEnrolmentRequired(MfaEnrolmentRequiredException e) {
        return Problems.of(SecurityProblems.MFA_ENROLMENT_REQUIRED, e.getMessage());
    }

    @ExceptionHandler(SessionRequiredException.class)
    ProblemDetail onSessionRequired(SessionRequiredException e) {
        return Problems.of(SecurityProblems.SESSION_REQUIRED, e.getMessage());
    }

    @ExceptionHandler(SecondFactorRequiredException.class)
    ProblemDetail onSecondFactorRequired(SecondFactorRequiredException e) {
        return Problems.of(SecurityProblems.MFA_REQUIRED, e.getMessage());
    }

    @ExceptionHandler(SecondFactorInvalidException.class)
    ProblemDetail onSecondFactorInvalid(SecondFactorInvalidException e) {
        return Problems.of(SecurityProblems.SECOND_FACTOR_INVALID, e.getMessage());
    }

    @ExceptionHandler(SignInExpiredException.class)
    ProblemDetail onSignInExpired(SignInExpiredException e) {
        return Problems.of(SecurityProblems.SIGN_IN_EXPIRED, e.getMessage());
    }

    @ExceptionHandler(LoginThrottledException.class)
    ResponseEntity<ProblemDetail> onLoginThrottled(LoginThrottledException e) {
        // ponytail: fixed hint, the limiter's real unlock time is not exposed; surface it if clients need precision
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .body(Problems.of(SecurityProblems.LOGIN_THROTTLED, e.getMessage()));
    }

    @ExceptionHandler(PasswordPolicyException.class)
    ProblemDetail onPasswordPolicy(PasswordPolicyException e) {
        return Problems.of(SecurityProblems.PASSWORD_POLICY, e.getMessage());
    }

    @ExceptionHandler(ReauthenticationRequiredException.class)
    ProblemDetail onReauthenticationRequired(ReauthenticationRequiredException e) {
        return Problems.of(SecurityProblems.REAUTHENTICATION_REQUIRED, e.getMessage());
    }

    @ExceptionHandler(ReauthenticationFailedException.class)
    ProblemDetail onReauthenticationFailed(ReauthenticationFailedException e) {
        return Problems.of(SecurityProblems.REAUTHENTICATION_FAILED, e.getMessage());
    }

    @ExceptionHandler({BadCredentialsException.class, DisabledException.class})
    ProblemDetail onBadCredentials(Exception e) {
        return Problems.of(SecurityProblems.INVALID_CREDENTIALS, "Invalid username or password.");
    }
}
