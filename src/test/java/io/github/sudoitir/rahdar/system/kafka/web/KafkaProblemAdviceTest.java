package io.github.sudoitir.rahdar.system.kafka.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.system.kafka.KafkaProblemException;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblems;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

/** A Kafka problem says which system refused, so a screen does not word every refusal as the broker's. */
class KafkaProblemAdviceTest {

    private final KafkaProblemAdvice advice = new KafkaProblemAdvice();

    @Test
    void aConnectRefusalNamesTheConnectWorkerAndKeepsItsDetail() {
        ProblemDetail problem = advice.onProblem(new KafkaProblemException(
                KafkaProblems.INVALID_CONNECTOR_CONFIG, "topics: Missing required configuration"));

        assertThat(problem.getStatus()).isEqualTo(422);
        assertThat(problem.getDetail()).isEqualTo("topics: Missing required configuration");
        assertThat(problem.getProperties())
                .containsEntry("system", "kafka-connect")
                .containsEntry("refusedBy", "the Kafka Connect worker");
    }

    @Test
    void aQuotaRefusalNamesTheBroker() {
        ProblemDetail problem = advice.onProblem(
                new KafkaProblemException(KafkaProblems.INVALID_QUOTA, "producer_byte_rate is invalid"));

        assertThat(problem.getProperties())
                .containsEntry("system", "kafka-broker")
                .containsEntry("refusedBy", "the Kafka broker");
    }

    @Test
    void aConflictOfConnectIsStillAConflictThatNamesConnect() {
        ProblemDetail problem = advice.onProblem(
                new KafkaProblemException(KafkaProblems.CONNECTOR_EXISTS, "Connector s3 already exists"));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("system", "kafka-connect");
    }
}
