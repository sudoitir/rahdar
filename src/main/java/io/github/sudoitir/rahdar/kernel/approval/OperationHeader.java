package io.github.sudoitir.rahdar.kernel.approval;

import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Names the operation a request made in its response, so a client can open it. */
final class OperationHeader {

    static final String NAME = "X-Rahdar-Operation";

    private OperationHeader() {}

    /** On the request's own thread, the first operation it makes; anywhere else, nothing. */
    static void set(UUID operationId) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request) {
            HttpServletResponse response = request.getResponse();
            if (response != null && !response.isCommitted() && response.getHeader(NAME) == null) {
                response.setHeader(NAME, operationId.toString());
            }
        }
    }
}
