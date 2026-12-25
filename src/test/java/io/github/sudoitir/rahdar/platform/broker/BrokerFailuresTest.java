package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.support.Unanswered;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every SDK reason lands on the one Rahdar kind an operator saw for it before. */
class BrokerFailuresTest {

    private static BrokerException failure(String reason, Map<String, String> metadata) {
        return new BrokerException(
                Status.UNKNOWN, ErrorInfo.of(reason, metadata), Dispatch.REJECTED, null, "message for " + reason);
    }

    static Stream<Arguments> connectionKinds() {
        return Stream.of(
                Arguments.of(ErrorReasons.UNREACHABLE, BrokerConnectionException.Kind.UNREACHABLE),
                Arguments.of(ErrorReasons.RATE_LIMITED, BrokerConnectionException.Kind.THROTTLED),
                Arguments.of(ErrorReasons.CREDENTIALS_REJECTED, BrokerConnectionException.Kind.CREDENTIALS_REJECTED),
                Arguments.of(ErrorReasons.NOT_AUTHORIZED, BrokerConnectionException.Kind.NOT_AUTHORIZED),
                Arguments.of(ErrorReasons.UNEXPECTED_SYSTEM, BrokerConnectionException.Kind.NOT_ARTEMIS),
                Arguments.of(ErrorReasons.ENDPOINT_NOT_FOUND, BrokerConnectionException.Kind.WRONG_PATH),
                Arguments.of(ErrorReasons.TLS_HANDSHAKE_FAILED, BrokerConnectionException.Kind.TLS_FAILED),
                Arguments.of(ErrorReasons.UNSUPPORTED_VERSION, BrokerConnectionException.Kind.UNSUPPORTED_VERSION),
                Arguments.of(ErrorReasons.BAD_RESPONSE, BrokerConnectionException.Kind.BAD_RESPONSE),
                Arguments.of(ErrorReasons.RESPONSE_TOO_LARGE, BrokerConnectionException.Kind.BAD_RESPONSE),
                Arguments.of(ErrorReasons.CALL_REFUSED, BrokerConnectionException.Kind.UNREACHABLE));
    }

    @ParameterizedTest
    @MethodSource("connectionKinds")
    void aConnectionFailureKeepsItsKindAndTheSdkMessage(String reason, BrokerConnectionException.Kind kind) {
        RuntimeException translated = BrokerFailures.translate(failure(reason, Map.of()));

        assertThat(translated).isInstanceOf(BrokerConnectionException.class);
        assertThat(((BrokerConnectionException) translated).kind()).isEqualTo(kind);
        assertThat(translated).hasMessage("message for " + reason);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "java.lang.Exception : User not authorized to access operation: createDivert",
                "java.lang.SecurityException : not allowed",
                "org.apache.activemq.artemis.api.core.ActiveMQSecurityException : AMQ229032: no permission"
            })
    void aCallTheBrokersRolesOrTheAgentsPolicyRefuseIsNotAnUnreadableAnswer(String error) {
        RuntimeException translated = BrokerFailures.translate(
                failure(ErrorReasons.BAD_RESPONSE, Map.of(BrokerFailures.NATIVE_ERROR, error)));

        BrokerConnectionException refused = (BrokerConnectionException) translated;
        assertThat(refused.kind()).isEqualTo(BrokerConnectionException.Kind.NOT_AUTHORIZED);
        assertThat(refused.refusedOperation()).isTrue();
    }

    @Test
    void aKafkaAnswerRahdarDoesNotMapIsNotReportedAsAMissingArtemisBroker() {
        RuntimeException translated = BrokerFailures.translate(
                failure(ErrorReasons.UNEXPECTED_SYSTEM, Map.of("kafka.code", "SomeKafkaException")));

        BrokerConnectionException connection = (BrokerConnectionException) translated;
        assertThat(connection.kind()).isEqualTo(BrokerConnectionException.Kind.BAD_RESPONSE);
        assertThat(connection.system()).isEqualTo("Kafka");
    }

    @Test
    void aRabbitMqAnswerRahdarDoesNotMapIsNotReportedAsAMissingArtemisBroker() {
        BrokerConnectionException connection = (BrokerConnectionException) BrokerFailures.translate(
                failure(ErrorReasons.UNEXPECTED_SYSTEM, Map.of("rabbitmq.http_status", "500")));

        assertThat(connection.kind()).isEqualTo(BrokerConnectionException.Kind.WRONG_PATH);
        assertThat(connection.system()).isEqualTo("RabbitMQ");
    }

    @Test
    void anArtemisAgentThatIsNotABrokerStillReadsAsNotArtemis() {
        BrokerConnectionException connection = (BrokerConnectionException)
                BrokerFailures.translate(failure(ErrorReasons.UNEXPECTED_SYSTEM, Map.of("artemis.code", "x")));

        assertThat(connection.kind()).isEqualTo(BrokerConnectionException.Kind.NOT_ARTEMIS);
    }

    @Test
    void aKafkaRequestTheBrokersAreTooOldForIsAFeatureGapNotAnUnsupportedCluster() {
        RuntimeException translated = BrokerFailures.translate(failure(
                ErrorReasons.UNSUPPORTED_VERSION,
                Map.of(
                        "kafka.code",
                        "UnsupportedVersionException",
                        "kafka.error",
                        "The node does not support LIST_TRANSACTIONS")));

        assertThat(translated).isInstanceOf(ConflictException.class);
        assertThat(translated.getMessage())
                .contains("Kafka", "LIST_TRANSACTIONS")
                .doesNotContain("Artemis");
    }

    @Test
    void aKafkaAclRefusalCarriesTheSystemSoTheOperatorIsToldWhichBrokerRefused() {
        BrokerConnectionException connection = (BrokerConnectionException) BrokerFailures.translate(
                failure(ErrorReasons.NOT_AUTHORIZED, Map.of("kafka.code", "TopicAuthorizationException")));

        assertThat(connection.kind()).isEqualTo(BrokerConnectionException.Kind.NOT_AUTHORIZED);
        assertThat(connection.system()).isEqualTo("Kafka");
    }

    @Test
    void theNativeErrorOfKafkaAndRabbitMqIsFoundWhereArtemisKeepsItsOwn() {
        BrokerException kafka = failure(ErrorReasons.UNEXPECTED_SYSTEM, Map.of("kafka.error", "boom"));
        BrokerException rabbit = failure(ErrorReasons.UNEXPECTED_SYSTEM, Map.of("rabbitmq.error", "bang"));

        assertThat(BrokerFailures.answeredError(BrokerFailures.translate(kafka)))
                .contains("boom");
        assertThat(BrokerFailures.answeredError(BrokerFailures.translate(rabbit)))
                .contains("bang");
    }

    static Stream<Arguments> refusalKinds() {
        return Stream.of(
                Arguments.of(ErrorReasons.RESOURCE_GONE, Map.of(), ManagementRefusal.Kind.ALREADY),
                Arguments.of(ErrorReasons.RESOURCE_EXISTS, Map.of(), ManagementRefusal.Kind.ALREADY),
                Arguments.of(
                        ErrorReasons.RESOURCE_EXISTS,
                        Map.of("differing", "address,routing-type"),
                        ManagementRefusal.Kind.ARGUMENT),
                Arguments.of(ErrorReasons.HAS_CHILDREN, Map.of(), ManagementRefusal.Kind.BOUND_SUBSCRIPTIONS),
                Arguments.of(ErrorReasons.HAS_CONSUMERS, Map.of(), ManagementRefusal.Kind.HAS_CONSUMERS),
                Arguments.of(ErrorReasons.IMMUTABLE_FIELD, Map.of(), ManagementRefusal.Kind.ARGUMENT),
                Arguments.of(ErrorReasons.INVALID_FILTER, Map.of(), ManagementRefusal.Kind.ARGUMENT),
                Arguments.of(
                        ErrorReasons.INVALID_ARGUMENT,
                        Map.of("artemis.code", "AMQ229020"),
                        ManagementRefusal.Kind.ARGUMENT));
    }

    @ParameterizedTest
    @MethodSource("refusalKinds")
    void aRefusalKeepsItsKind(String reason, Map<String, String> metadata, ManagementRefusal.Kind kind) {
        RuntimeException translated = BrokerFailures.translate(failure(reason, metadata));

        assertThat(translated).isInstanceOf(ManagementRefusal.class);
        assertThat(((ManagementRefusal) translated).kind()).isEqualTo(kind);
    }

    @Test
    void aQueueNoLongerOnTheNodeSaysSoAndAsksForARefresh() {
        RuntimeException translated = BrokerFailures.translate(failure(
                ErrorReasons.RESOURCE_GONE,
                Map.of("artemis.code", "InstanceNotFoundException", "artemis.error", "javax.management.X")));

        assertThat(translated).hasMessageContaining("no longer on this node").hasMessageContaining("Refresh");
    }

    @Test
    void aMessageNoQueueReceivedIsAConflictThatSaysNothingWasStored() {
        assertThat(BrokerFailures.translate(failure(ErrorReasons.NOT_ROUTED, Map.of())))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("not-routed"));
        assertThat(BrokerFailures.notRouted("orders", "eu"))
                .hasMessage("No queue received the message: the exchange 'orders' has no binding that matches"
                        + " routing key 'eu'. Nothing was stored.");
    }

    @Test
    void anOperationTheKindDoesNotHaveIsAConflictWithTheDriversReason() {
        assertThat(BrokerFailures.translate(failure(ErrorReasons.NOT_SUPPORTED, Map.of())))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("unsupported-on-kind"));
    }

    @Test
    void aFullDestinationIsAConflict() {
        assertThat(BrokerFailures.translate(failure(ErrorReasons.DESTINATION_FULL, Map.of())))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("destination-full"));
    }

    @Test
    void aQueueWithConsumersNamesTheWayThrough() {
        assertThat(BrokerFailures.translate(failure(ErrorReasons.HAS_CONSUMERS, Map.of())))
                .hasMessageContaining("disconnectConsumers=true");
    }

    @Test
    void anArgumentTheBrokerDidNotRefuseIsTheCallersMistake() {
        assertThat(BrokerFailures.translate(failure(ErrorReasons.INVALID_ARGUMENT, Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theCallGuardsRefusalStaysAProgrammingError() {
        assertThat(BrokerFailures.translate(failure(ErrorReasons.CALL_REFUSED, Map.of(BrokerFailures.GUARD, "x"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectedCredentialsNameTheAccountByPlane() {
        BrokerConnectionException data = (BrokerConnectionException) BrokerFailures.translate(
                failure(ErrorReasons.CREDENTIALS_REJECTED, Map.of(ErrorReasons.PLANE, Plane.DATA.name())));
        BrokerConnectionException management = (BrokerConnectionException) BrokerFailures.translate(
                failure(ErrorReasons.CREDENTIALS_REJECTED, Map.of(ErrorReasons.PLANE, Plane.MANAGEMENT.name())));

        assertThat(data.account()).isEqualTo(BrokerAccount.CORE);
        assertThat(management.account()).isEqualTo(BrokerAccount.MANAGEMENT);
    }

    @Test
    void theBrokersOwnTextIsKeptForTheCaller() {
        RuntimeException translated =
                BrokerFailures.translate(failure(ErrorReasons.BAD_RESPONSE, Map.of("artemis.error", "AMQ1: no")));

        assertThat(BrokerFailures.answeredError(translated)).contains("AMQ1: no");
    }

    @Test
    void aPreconditionWithAReasonOfItsOwnKeepsItsType() {
        RuntimeException refusal = BrokerFailures.preconditionFailed(failure(ErrorReasons.IMMUTABLE_FIELD, Map.of()));
        assertThat(refusal).isInstanceOf(ConflictException.class);
        assertThat(((ConflictException) refusal).type()).isEqualTo(BrokerProblems.IMMUTABLE_FIELD);
    }

    @ParameterizedTest
    @MethodSource("reasonsAndTheSlugsTheyAlwaysHad")
    void aPreconditionKeepsTheSlugItsReasonAlwaysMadeForIt(String reason, String slug) {
        RuntimeException refusal = BrokerFailures.preconditionFailed(failure(reason, Map.of()));
        assertThat(refusal).isInstanceOf(ConflictException.class);
        assertThat(((ConflictException) refusal).type().slug()).isEqualTo(slug);
    }

    private static Stream<Arguments> reasonsAndTheSlugsTheyAlwaysHad() {
        return Stream.of(
                Arguments.of(ErrorReasons.INVALID_ARGUMENT, "invalid-argument"),
                Arguments.of(ErrorReasons.ENDPOINT_NOT_FOUND, "endpoint-not-found"),
                Arguments.of(ErrorReasons.UNSUPPORTED_VERSION, "unsupported-version"),
                Arguments.of(ErrorReasons.IMMUTABLE_FIELD, "immutable-field"),
                Arguments.of(ErrorReasons.HAS_CONSUMERS, "has-consumers"),
                Arguments.of(ErrorReasons.NOT_EMPTY, "not-empty"),
                Arguments.of(ErrorReasons.DELIVERY_STALE, "delivery-stale"));
    }

    @Test
    void aPreconditionWithAReasonNoTypeNamesIsStillAConflict() {
        // The reason set is open: a driver may report one this release does not know, and it was always a 409.
        RuntimeException refusal = BrokerFailures.preconditionFailed(failure("SOMETHING_NEW", Map.of()));
        assertThat(refusal).isInstanceOf(ConflictException.class);
        assertThat(((ConflictException) refusal).type()).isEqualTo(BrokerProblems.PRECONDITION_REFUSED);
    }

    @Test
    void onlyAChangeThatMayHaveLeftIsInDoubt() {
        assertThat(Unanswered.change())
                .isInstanceOf(ChangeInDoubtException.class)
                .hasMessage(ChangeInDoubtException.ADVICE + " Cause: " + Unanswered.WORDS);
        assertThat(Unanswered.notSent())
                .isExactlyInstanceOf(BrokerConnectionException.class)
                .hasMessage(Unanswered.WORDS);
        assertThatThrownBy(() -> BrokerFailures.change(() -> {
                    throw failure(ErrorReasons.HAS_CONSUMERS, Map.of());
                }))
                .isNotInstanceOf(ChangeInDoubtException.class)
                .hasMessageContaining("consumers attached");
    }

    @Test
    void aChangeTranslatedByTheCallBelowIsStillInDoubt() {
        assertThatThrownBy(() -> BrokerFailures.change(() -> {
                    throw BrokerFailures.translate(Unanswered.timeout(Dispatch.IN_DOUBT));
                }))
                .isInstanceOf(ChangeInDoubtException.class);
    }

    @Test
    void aSecretTheBrokerQuotedIsNotInWhatADoubtSays() {
        assertThatThrownBy(() -> BrokerFailures.change(() -> {
                    throw new BrokerException(
                            Status.UNAVAILABLE,
                            ErrorInfo.of(ErrorReasons.UNREACHABLE),
                            Dispatch.IN_DOUBT,
                            null,
                            "lost with password=example");
                }))
                .hasMessageNotContaining("example");
    }
}
