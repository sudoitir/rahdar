package io.github.sudoitir.rahdar.kernel.core;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED;
import static org.springframework.http.HttpStatus.NOT_ACCEPTABLE;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.PRECONDITION_FAILED;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;
import static org.springframework.http.HttpStatus.UNSUPPORTED_MEDIA_TYPE;

/** The problem types every module shares: the failures the API reports whatever the feature (ADR-0260). */
public final class CoreProblems {

    public static final ProblemType UNAUTHENTICATED = ProblemType.define(
            "unauthenticated",
            "Authentication required",
            "The request carried no credentials, or a session or token that is not valid. Sign in again, or send a valid API token.",
            UNAUTHORIZED);

    public static final ProblemType ACCESS_DENIED = ProblemType.define(
            "access-denied",
            "Access denied",
            "The caller is signed in but may not do this. The detail names what is missing; ask an administrator for the permission.",
            FORBIDDEN);

    public static final ProblemType RESOURCE_FORBIDDEN = ProblemType.define(
            "resource-forbidden",
            "Access denied",
            "The caller has the permission, but not on this cluster or resource. The problem's permission and resource properties say which.",
            FORBIDDEN);

    public static final ProblemType NOT_FOUND_TYPE = ProblemType.define(
            "not-found",
            "Resource not found",
            "No such resource or route. The resource may have been deleted, or the id may belong to another cluster.",
            NOT_FOUND);

    public static final ProblemType INVALID_VALUE = ProblemType.define(
            "invalid-value",
            "Invalid value",
            "A parameter or field holds a value the endpoint does not accept. The detail names it; correct it and retry.",
            BAD_REQUEST);

    public static final ProblemType VALIDATION = ProblemType.define(
            "validation",
            "Invalid request",
            "One or more fields of the body are invalid. The errors property lists each field with its message.",
            BAD_REQUEST);

    public static final ProblemType BAD_REQUEST_TYPE = ProblemType.defineClientError(
            "bad-request",
            "Bad request",
            "The request could not be read or completed: a malformed body, an unreadable parameter or another client error the framework reports.");

    public static final ProblemType INVALID_API_VERSION = ProblemType.define(
            "invalid-api-version",
            "Unsupported API version",
            "The path names an API version that does not exist. Use v1.",
            BAD_REQUEST);

    public static final ProblemType METHOD_NOT_ALLOWED_TYPE = ProblemType.define(
            "method-not-allowed",
            "Method not allowed",
            "The endpoint does not serve this HTTP method. The Allow header lists the ones it does.",
            METHOD_NOT_ALLOWED);

    public static final ProblemType NOT_ACCEPTABLE_TYPE = ProblemType.define(
            "not-acceptable",
            "Not acceptable",
            "The endpoint cannot answer in any media type the Accept header allows.",
            NOT_ACCEPTABLE);

    public static final ProblemType UNSUPPORTED_MEDIA_TYPE_TYPE = ProblemType.define(
            "unsupported-media-type",
            "Unsupported media type",
            "The endpoint does not read the Content-Type of the body. Send application/json.",
            UNSUPPORTED_MEDIA_TYPE);

    public static final ProblemType CONSTRAINT_VIOLATION = ProblemType.define(
            "constraint-violation",
            "Conflict",
            "The change conflicts with something that already exists. Look the existing item up, or choose another name.",
            CONFLICT);

    public static final ProblemType STALE_PREVIEW = ProblemType.define(
            "stale-preview",
            "The preview is stale",
            "What the preview showed no longer matches the cluster, so nothing was changed. Preview again and confirm the new numbers.",
            PRECONDITION_FAILED,
            CONFLICT);

    public static final ProblemType TOO_MANY_HEAVY_REQUESTS = ProblemType.define(
            "too-many-heavy-requests",
            "Too many heavy requests at once",
            "Rahdar limits how many heavy reads run together so a console never loads a broker or the database. Wait Retry-After seconds and retry.",
            TOO_MANY_REQUESTS);

    public static final ProblemType HEAVY_REQUEST_TIMED_OUT = ProblemType.define(
            "heavy-request-timed-out",
            "The request reached its time bound",
            "A history read stopped at its time bound. Narrow the time range or the filters.",
            SERVICE_UNAVAILABLE);

    public static final ProblemType INTERNAL_ERROR = ProblemType.defineServerError(
            "internal-error",
            "Internal error",
            "Something Rahdar did not expect failed. The body never echoes the cause; the server log has it under the request id.");

    private CoreProblems() {}
}
