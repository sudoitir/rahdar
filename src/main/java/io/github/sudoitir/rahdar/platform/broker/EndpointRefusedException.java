package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Refusal;

/** A broker address the endpoint policy refuses: the request field it came from, and the rule that refused it. */
public class EndpointRefusedException extends RuntimeException {

    private final String field;
    private final transient Refusal refusal;

    public EndpointRefusedException(String field, Refusal refusal) {
        super(refusal.reason());
        this.field = field;
        this.refusal = refusal;
    }

    public String field() {
        return field;
    }

    public String rule() {
        return refusal.rule();
    }
}
