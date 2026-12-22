package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.GateContext;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Names the operation a request made in its response, so a client can open it. */
final class OperationHeader {

    private OperationHeader() {}

    /** On the request's own thread, the first operation it makes; anywhere else, nothing. */
    static void set(UUID operationId) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request) {
            HttpServletResponse response = request.getResponse();
            if (response != null
                    && !response.isCommitted()
                    && response.getHeader(GateContext.OPERATION_HEADER) == null) {
                response.setHeader(GateContext.OPERATION_HEADER, operationId.toString());
            }
        }
    }
}
