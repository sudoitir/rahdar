package io.github.sudoitir.rahdar.system.kafka.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.core.UnknownOutcome;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblemException;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblems;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

/** A Kafka problem says which system refused, so a screen does not word every refusal as the broker's. */
class KafkaProblemAdviceTest {

    private final KafkaProblemAdvice advice = new KafkaProblemAdvice();

    @Test
    void aConnectRefusalNamesTheConnectWorkerAndKeepsItsDetail() {
        ProblemDetail problem = advice.onProblem(
                new KafkaProblemException(
                        KafkaProblems.INVALID_CONNECTOR_CONFIG, "topics: Missing required configuration"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(422);
        assertThat(problem.getDetail()).isEqualTo("topics: Missing required configuration");
        assertThat(problem.getProperties())
                .containsEntry("system", "kafka-connect")
                .containsEntry("refusedBy", "the Kafka Connect worker");
    }

    @Test
    void aKafkaProblemRaisedOverABrokerFailureIsNotAnsweredAsTheBrokerFailure() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            // Registered first and unordered, as the generic broker advice is.
            context.register(BrokerFailureAdvice.class, KafkaProblemAdvice.class);
            context.refresh();
            ExceptionHandlerExceptionResolver resolver = new ExceptionHandlerExceptionResolver();
            resolver.setMessageConverters(List.of(new JacksonJsonHttpMessageConverter()));
            resolver.setApplicationContext(context);
            resolver.afterPropertiesSet();
            MockHttpServletResponse response = new MockHttpServletResponse();
            BrokerConnectionException refused = new BrokerConnectionException(
                    BrokerConnectionException.Kind.NOT_AUTHORIZED, "The account may not describeAcls");

            resolver.resolveException(
                    new MockHttpServletRequest(),
                    response,
                    null,
                    new KafkaProblemException(KafkaProblems.KAFKA_ACL_REFUSED, "Describe on the Cluster", refused));

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString())
                    .contains("kafka-acl-refused")
                    .doesNotContain("broker-not-authorized");
        }
    }

    @RestControllerAdvice
    static class BrokerFailureAdvice {
        @ExceptionHandler(BrokerConnectionException.class)
        ProblemDetail onBroker(BrokerConnectionException e) {
            ProblemDetail problem = ProblemDetail.forStatus(422);
            problem.setType(URI.create("https://rahdar.dev/problems/broker-not-authorized"));
            return problem;
        }
    }

    @Test
    void aQuotaRefusalNamesTheBroker() {
        ProblemDetail problem = advice.onProblem(
                new KafkaProblemException(KafkaProblems.INVALID_QUOTA, "producer_byte_rate is invalid"),
                new MockHttpServletRequest());

        assertThat(problem.getProperties())
                .containsEntry("system", "kafka-broker")
                .containsEntry("refusedBy", "the Kafka broker");
    }

    @Test
    void aConflictOfConnectIsStillAConflictThatNamesConnect() {
        ProblemDetail problem = advice.onProblem(
                new KafkaProblemException(KafkaProblems.CONNECTOR_EXISTS, "Connector s3 already exists"),
                new MockHttpServletRequest());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("system", "kafka-connect");
    }

    @Test
    void aConnectorChangeInDoubtIsNotRunAgainByARepeatWithTheSameKey() {
        MockHttpServletRequest doubt = new MockHttpServletRequest();
        MockHttpServletRequest unreachable = new MockHttpServletRequest();

        advice.onProblem(new KafkaProblemException(KafkaProblems.CONNECTOR_IN_DOUBT, "not confirmed"), doubt);
        advice.onProblem(new KafkaProblemException(KafkaProblems.CONNECT_UNREACHABLE, "down"), unreachable);

        assertThat(UnknownOutcome.marked(doubt)).isTrue();
        assertThat(UnknownOutcome.marked(unreachable)).isFalse();
    }
}
