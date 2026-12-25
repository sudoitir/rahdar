package io.github.sudoitir.rahdar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.sudoitir.rahdar.kernel.approval.EmergencyBrakes;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The approval gate covers what it claims to (ADR-0179):
 *
 * <ul>
 *   <li>every {@link Gated} method calls {@link OperationGate#run};
 *   <li>every gated type has exactly one {@link GatedOperation} bean, and every bean's type is gated somewhere, each
 *       with a parameters record of its own;
 *   <li>an endpoint documents the held {@code 202} ({@link HeldResponse}) exactly when it reaches a gated method that can
 *       be held, which {@link EmergencyBrakes} cannot;
 *   <li>every mutating endpoint reaches a gated method, unless it is listed with the reason.
 * </ul>
 *
 * <p>"Reaches" follows calls, method references and lambdas through the code base, from the endpoint method. It is a
 * static over-approximation: it shows that an endpoint can get to the gate, and the integration tests of each module
 * show that it does.
 */
class GateCoverageTest extends PostgresIntegrationTest {

    private static final String BASE = "io.github.sudoitir.rahdar.";

    private static final Set<String> MUTATIONS = Set.of(
            PostMapping.class.getName(),
            PutMapping.class.getName(),
            PatchMapping.class.getName(),
            DeleteMapping.class.getName());

    private static final Set<String> MAPPINGS = Set.of(
            GetMapping.class.getName(),
            PostMapping.class.getName(),
            PutMapping.class.getName(),
            PatchMapping.class.getName(),
            DeleteMapping.class.getName());

    private static final String READS = "reads or checks, and changes nothing anyone else sees";
    private static final String OWN = "changes only the caller's own account, sign-in, inbox or saved work";
    private static final String CONTROLS = "only ends or decides something that was already asked for";

    private static final String ASKS = "records what was asked or answered; it creates nothing and grants nothing";

    /**
     * Mutating endpoints that make no recorded change, and why. A {@code preview…} method needs no entry: it changes
     * nothing, and what it previews is gated.
     */
    private static final Map<String, String> UNGATED = Map.ofEntries(
            Map.entry(
                    "feature.alerting.web.MaintenanceController.end",
                    "ends a silence: alerts are sent again; maintenance.start gates the silence itself"),
            Map.entry(
                    "feature.alerting.web.AlertAnswersController.acknowledge",
                    "says who has an alert; it changes nothing the alert watches and silences nothing"),
            Map.entry(
                    "feature.alerting.web.AlertAnswersController.note",
                    "adds words to an alert and changes nothing else"),
            Map.entry(
                    "feature.alerting.web.AlertAnswersController.release",
                    "takes one's name off an alert; it changes nothing the alert watches"),
            Map.entry(
                    "feature.resources.web.ResourceDescriptionController.describe",
                    "says what a resource is for; it changes nothing on the broker and grants nothing"),
            Map.entry("feature.requests.web.RequestController.ask", ASKS),
            Map.entry("feature.requests.web.RequestController.answer", ASKS),
            Map.entry("feature.requests.web.RequestController.withdraw", ASKS),
            Map.entry(
                    "feature.apitokens.web.TokensController.revoke",
                    "revoking one's own token only takes access away from oneself; token.revoke-any gates another's"),
            Map.entry(
                    "feature.apitokens.web.TokensController.rotate",
                    "replaces one's own token with one of the same grants; it grants nothing new"),
            Map.entry("feature.auditexport.web.AuditChainController.cancel", CONTROLS),
            Map.entry(
                    "feature.auditexport.web.AuditChainController.start",
                    "only adds evidence; audit-chain.stop gates the way back"),
            Map.entry("feature.auditexport.web.AuditChainController.verify", READS),
            Map.entry(
                    "feature.auditexport.web.AuditDestinationController.test",
                    "sends one test message where the destination's records go already; it is recorded"),
            Map.entry(
                    "feature.auditexport.web.AuditHandOverController.start",
                    "only keeps more: a copy of a plugin's chain and its holds; plugin.disable gates the switch"),
            Map.entry(
                    "feature.auditexport.web.AuditHandOverController.giveUp",
                    "deletes a copy; the plugin goes on, and every hold stays until audit-hold.release"),
            Map.entry("feature.bulk.web.BulkController.stop", "only ends a run that was allowed or approved"),
            Map.entry(
                    "feature.plugins.web.PluginAdminController.checkUpdates",
                    "reads the update source and installs nothing"),
            Map.entry(
                    "feature.plugins.web.PluginAdminController.discard",
                    "drops a pending upload, which installs nothing"),
            Map.entry(
                    "feature.plugins.web.PluginAdminController.downloadUpdate",
                    "stores an update as a pending upload; plugin.activate-upload installs it"),
            Map.entry(
                    "feature.plugins.web.PluginAdminController.restart",
                    "restarts Rahdar for the plugins already changed through the gate"),
            Map.entry(
                    "feature.plugins.web.PluginAdminController.upload",
                    "stores a pending upload; plugin.activate-upload installs it"),
            Map.entry(
                    "kernel.auditfeed.web.LegalHoldController.place",
                    "only keeps records, which could be deleted while it waited; legal-hold.release gates the way back"),
            Map.entry(
                    "kernel.lifecycle.web.JobRunsController.run",
                    "does now what the job's schedule does anyway, under the settings that were allowed or approved"),
            Map.entry(
                    "feature.transfer.web.TransferController.resume",
                    "continues a run that was allowed or approved, with the same plan"),
            Map.entry("feature.transfer.web.TransferController.stop", "only ends a run that was allowed or approved"),
            Map.entry("feature.brokerconfig.web.BrokerConfigController.adopt", READS),
            Map.entry("feature.brokerconfig.web.BrokerConfigController.evaluate", READS),
            Map.entry("feature.brokerconfig.web.BrokerConfigController.importXml", READS),
            Map.entry("feature.diagnostics.web.DiagnosticsController.consoleError", READS),
            Map.entry("feature.diagnostics.web.DiagnosticsController.download", READS),
            Map.entry("feature.diagnostics.web.DiagnosticsController.prepare", READS),
            Map.entry("feature.messages.web.LogTailController.tail", READS),
            Map.entry("feature.sets.web.SetController.planSet", READS),
            Map.entry("feature.setupreview.web.SetupReviewController.runSetupReview", READS),
            Map.entry("kernel.approval.web.ApprovalPolicyController.trial", READS),
            Map.entry("feature.sql.web.SqlController.fields", READS),
            Map.entry("feature.sql.web.SqlController.plan", READS),
            Map.entry("feature.sql.web.SqlController.query", READS),
            Map.entry("feature.sql.web.SqlController.verify", READS),
            Map.entry("system.kafka.web.KafkaController.findHanging", READS),
            Map.entry("feature.alerting.web.NotificationChannelsController.test", READS),
            Map.entry("feature.alerting.web.NotificationChannelsController.testConfiguration", READS),
            Map.entry("feature.identitylocal.web.AuthController.changePassword", OWN),
            Map.entry("feature.identitylocal.web.MfaController.confirmTotp", OWN),
            Map.entry("feature.identitylocal.web.MfaController.passkeyOptions", OWN),
            Map.entry("feature.identitylocal.web.MfaController.regenerateRecoveryCodes", OWN),
            Map.entry("feature.identitylocal.web.MfaController.registerPasskey", OWN),
            Map.entry("feature.identitylocal.web.MfaController.removePasskey", OWN),
            Map.entry("feature.identitylocal.web.MfaController.removeTotp", OWN),
            Map.entry("feature.identitylocal.web.MfaController.revokeTrustedDevice", OWN),
            Map.entry("feature.identitylocal.web.MfaController.revokeTrustedDevices", OWN),
            Map.entry("feature.identitylocal.web.MfaController.startTotp", OWN),
            Map.entry("feature.sql.web.QueryHistoryController.delete", OWN),
            Map.entry("feature.sql.web.QueryHistoryController.deleteAll", OWN),
            Map.entry("feature.sql.web.SavedQueryController.create", OWN),
            Map.entry("feature.sql.web.SavedQueryController.delete", OWN),
            Map.entry("feature.sql.web.SavedQueryController.update", OWN),
            Map.entry("kernel.inbox.web.InboxController.delete", OWN),
            Map.entry("kernel.inbox.web.InboxController.read", OWN),
            Map.entry("kernel.preferences.web.PreferenceController.change", OWN),
            Map.entry("kernel.security.web.AuthSessionController.endOtherOwnSessions", OWN),
            Map.entry("feature.boards.web.BoardController.create", OWN),
            Map.entry("feature.boards.web.BoardController.delete", OWN),
            Map.entry("feature.boards.web.BoardController.update", OWN),
            Map.entry("kernel.views.web.SavedViewController.create", OWN),
            Map.entry("kernel.views.web.SavedViewController.delete", OWN),
            Map.entry("kernel.views.web.SavedViewController.update", OWN),
            Map.entry("kernel.security.web.AuthSessionController.endOwnSession", OWN),
            Map.entry("kernel.security.web.AuthSessionController.login", OWN),
            Map.entry("kernel.security.web.AuthSessionController.logout", OWN),
            Map.entry("kernel.security.web.AuthSessionController.reauthenticate", OWN),
            Map.entry("kernel.security.web.AuthSessionController.secondFactor", OWN),
            Map.entry("kernel.security.web.AuthSessionController.secondFactorOptions", OWN),
            Map.entry("feature.sql.web.SqlController.stop", CONTROLS),
            Map.entry(
                    "kernel.approval.web.ApprovalPolicyController.withdraw",
                    "forgets policies that do not decide yet, and takes back permissions that mean nothing until they do"),
            Map.entry("kernel.approval.web.HeldOperationController.cancel", CONTROLS),
            Map.entry("platform.pluginclusters.web.PluginClusterController.look", READS),
            Map.entry("kernel.approval.web.HeldOperationController.decide", CONTROLS),
            Map.entry("feature.alerting.web.NotificationChannelsController.retry", CONTROLS));

    private static final String REFUSAL = "records only that the request was refused, before the gate";
    private static final String DRY_RUN = "records only a dry run, which changes nothing";
    private static final String WAITS =
            "policies that wait while a plugin decides change nothing that is held; plugin.disable gates the switch to them";
    private static final String HANDED_OVER = "a lambda handed to the gated method, which runs it inside the gate";

    /** Methods that open an audit row past the gate, by endpoint, and why nothing changes there. */
    private static final Map<String, String> UNGATED_BRANCH = Map.ofEntries(
            Map.entry(
                    "feature.brokerconfig.web.BrokerConfigController.apply by BrokerConfigApplyService.plan", DRY_RUN),
            Map.entry("kernel.approval.web.ApprovalPolicyController.importPolicies by PolicyHandOver.stage", WAITS),
            Map.entry(
                    "kernel.approval.web.ApprovalPolicyController.importPolicies by AdministrationAuditRecorder.changed",
                    WAITS),
            Map.entry("feature.messages.web.MessageController.action by MessageService.begin", DRY_RUN),
            Map.entry("feature.messages.web.MessageController.send by MessageService.begin", DRY_RUN),
            Map.entry("feature.messages.web.ProduceController.produce by ProduceService.produce", REFUSAL),
            Map.entry("kernel.settings.web.SecretsController.rotate by SecretRotationService.refused", REFUSAL),
            Map.entry(
                    "kernel.security.web.UsersController.endSessionOf by AdministrationAuditRecorder.changed",
                    HANDED_OVER),
            Map.entry(
                    "kernel.security.web.UsersController.endSessionOf by AuthenticationAuditRecorder.loggedOut",
                    HANDED_OVER),
            Map.entry("platform.clusters.web.ClusterController.register by ClusterService.checkConnection", DRY_RUN),
            Map.entry("platform.clusters.web.ClusterController.update by ClusterService.reachUpdate", DRY_RUN),
            Map.entry(
                    "platform.pluginclusters.web.PluginClusterController.register by PluginClusterService.audited",
                    DRY_RUN),
            Map.entry(
                    "platform.pluginclusters.web.PluginClusterController.update by PluginClusterService.audited",
                    DRY_RUN),
            Map.entry("system.kafka.web.KafkaSchemaController.delete by KafkaSchemaReviews.runDelete", HANDED_OVER),
            Map.entry("system.kafka.web.KafkaSchemaController.register by KafkaSchemaReviews.runRegister", HANDED_OVER),
            Map.entry(
                    "system.kafka.web.KafkaSchemaController.setCompatibility by KafkaSchemaReviews.runCompatibility",
                    HANDED_OVER),
            Map.entry(
                    "system.kafka.web.KafkaSchemaController.setDefault by KafkaSchemaReviews.runDefault", HANDED_OVER));

    private static final String RABBITMQ_ATTRIBUTES =
            "a definition as RabbitMQ lists it to any administrator; Rahdar writes no kind whose definition holds one";

    /** Parameters whose name says credential, or whose keys are not fixed, that hold no credential, and why. */
    private static final String OAUTH_EXTENSIONS =
            "names such as a logical cluster, sent beside a token; an approver should see them";

    private static final Map<String, String> NOT_SECRET = Map.ofEntries(
            Map.entry("cluster.register /connection/credentials/oauth/extensions", OAUTH_EXTENSIONS),
            Map.entry("cluster.update /connection/credentials/oauth/extensions", OAUTH_EXTENSIONS),
            Map.entry("access-rule.clear /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("access-rule.set /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("namespace.create /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("namespace.delete /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("namespace.update /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("policy.clear /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("policy.set /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("rabbitmq.exchange.create /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("rabbitmq.queue.create /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("route.create /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("route.delete /attributes", RABBITMQ_ATTRIBUTES),
            Map.entry("subscription.create /attributes", "a queue's settings, such as its filter and ring size"),
            Map.entry("subscription.update /before", "a queue's settings, such as its filter and ring size"),
            Map.entry("destination.create-address /attributes", "a destination's routing types and durability"),
            Map.entry("destination.create /settings", "topic settings, none of which Kafka marks sensitive"),
            Map.entry("destination.truncate /cut/offsets", "a partition number and an offset"),
            Map.entry("subscription.seek /offsets", "an offset for each partition, which is a number"),
            Map.entry("kafka.client-quota.change /before", "limits, which are numbers"),
            Map.entry("kafka.client-quota.change /set", "limits, which are numbers"),
            Map.entry(
                    "kafka.connector.change /before", "the settings that are not secret; the secret ones are left out"),
            Map.entry("kafka.connector.change /set", "the settings that are not secret; /secretSet holds the others"));

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("io.github.sudoitir.rahdar");

    @Autowired
    List<GatedOperation<?>> operations;

    /** The gated methods, and the one that takes any published type to the gate, so it cannot name one. */
    private static Set<String> gates() {
        Set<String> gates = gatedMethods().stream().map(GateCoverageTest::id).collect(Collectors.toSet());
        gates.add(id(runsAnyType()));
        return gates;
    }

    private static JavaMethod runsAnyType() {
        return CLASSES.get(OperationTypes.class).getMethods().stream()
                .filter(method -> method.getName().equals("run"))
                // The shorter one only calls it.
                .max(Comparator.comparingInt(method -> method.getParameters().size()))
                .orElseThrow();
    }

    @Test
    void everyGatedMethodCallsTheGate() {
        assertThat(callsTheGate(runsAnyType()))
                .as("running an operation by its type calls the gate")
                .isTrue();
        List<JavaMethod> gated = gatedMethods();

        assertThat(gated).as("the scan sees the gated methods").hasSizeGreaterThan(40);
        assertThat(gated.stream()
                        .filter(m -> !callsTheGate(m))
                        .map(GateCoverageTest::id)
                        .toList())
                .as("a @Gated method that never calls OperationGate.run")
                .isEmpty();
    }

    @Test
    void everyGatedTypeHasOneOperationAndEachOperationItsOwnParameters() {
        Set<String> gatedTypes = gatedMethods().stream()
                .map(m -> m.reflect().getAnnotation(Gated.class).value())
                .collect(Collectors.toCollection(TreeSet::new));
        Map<String, List<String>> beansByType = new TreeMap<>();
        Map<String, List<String>> typesByParams = new TreeMap<>();
        for (GatedOperation<?> operation : operations) {
            beansByType
                    .computeIfAbsent(operation.type(), t -> new ArrayList<>())
                    .add(operation.getClass().getName());
            typesByParams
                    .computeIfAbsent(operation.paramsType().getName(), t -> new ArrayList<>())
                    .add(operation.type());
        }

        assertThat(beansByType.keySet())
                .as("the operation types with a bean are exactly the gated ones")
                .containsExactlyInAnyOrderElementsOf(gatedTypes);
        assertThat(beansByType)
                .as("a gated type with more than one operation bean")
                .allSatisfy((type, beans) -> assertThat(beans).as(type).hasSize(1));
        assertThat(typesByParams)
                .as("a parameters record shared by several operation types")
                .allSatisfy((params, types) -> assertThat(types).as(params).hasSize(1));
        assertThat(operations)
                .as("parameters are a record, which the gate hashes and replays")
                .allSatisfy(
                        o -> assertThat(o.paramsType().isRecord()).as(o.type()).isTrue());
    }

    @Test
    void anEndpointDocumentsTheHeldResponseExactlyWhenItReachesTheGate() {
        Set<String> gated = gates();
        gatedMethods().stream()
                .filter(m -> EmergencyBrakes.TYPES.contains(
                        m.reflect().getAnnotation(Gated.class).value()))
                .map(GateCoverageTest::id)
                .forEach(gated::remove);
        List<String> undocumented = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        for (JavaMethod endpoint : endpoints()) {
            boolean reaches = reaches(endpoint, gated);
            boolean documented = endpoint.isAnnotatedWith(HeldResponse.class);
            if (reaches && !documented) {
                undocumented.add(id(endpoint));
            } else if (documented && !reaches) {
                stale.add(id(endpoint));
            }
        }

        assertThat(undocumented)
                .as("an endpoint that can be held but does not declare @HeldResponse")
                .isEmpty();
        assertThat(stale)
                .as("an endpoint that declares @HeldResponse but reaches no gated method")
                .isEmpty();
    }

    @Test
    void everythingThatIsNeverHeldIsAnOperation() {
        assertThat(operations.stream().map(GatedOperation::type))
                .as("a type in EmergencyBrakes that no operation has, such as one that was renamed")
                .containsAll(EmergencyBrakes.TYPES);
    }

    @Test
    void everyMutatingEndpointReachesTheGateOrSaysWhyNot() {
        Set<String> gated = gates();
        Set<String> ungated = new TreeSet<>();
        Set<String> needlessly = new TreeSet<>();
        Set<String> seen = new HashSet<>();
        for (JavaMethod endpoint : endpoints()) {
            if (!isMutation(endpoint)) {
                continue;
            }
            boolean reaches = reaches(endpoint, gated);
            String name = id(endpoint);
            boolean listed = UNGATED.containsKey(name);
            seen.add(name);
            if (!reaches && !listed && !endpoint.getName().startsWith("preview")) {
                ungated.add(name);
            } else if (reaches && listed) {
                needlessly.add(name);
            }
        }

        assertThat(ungated)
                .as("a mutating endpoint that reaches no gated method: gate it, or list it in UNGATED with the reason")
                .isEmpty();
        assertThat(needlessly).as("listed as ungated but reaches the gate").isEmpty();
        assertThat(seen).as("a listed endpoint that is gone").containsAll(UNGATED.keySet());
    }

    /**
     * One gated branch does not cover the others. From each endpoint this follows the calls that pass no gated method,
     * and stops at the work a gated method runs in its own class, which a dry run shares with it. A method that opens an
     * audit row and is still reached can record a change that no operation holds.
     */
    @Test
    void noBranchOfAMutatingEndpointRecordsAChangePastTheGate() {
        Set<String> gated = gates();
        Set<JavaCodeUnit> work = new HashSet<>();
        for (JavaMethod method : gatedMethods()) {
            for (JavaCodeUnit unit : bodyOf(method)) {
                accessesOf(unit).stream()
                        .flatMap(access -> targetsOf(access).stream())
                        .filter(callee -> callee.getOwner().equals(method.getOwner()))
                        .forEach(work::add);
            }
        }
        Map<String, String> past = new TreeMap<>();
        for (JavaMethod endpoint : endpoints()) {
            String name = id(endpoint);
            if (isMutation(endpoint)
                    && !UNGATED.containsKey(name)
                    && !endpoint.getName().startsWith("preview")) {
                recordersPastTheGate(endpoint, gated, work)
                        .forEach((recorder, path) -> past.put(name + " by " + recorder, path));
            }
        }

        assertThat(past.entrySet().stream()
                        .filter(e -> !UNGATED_BRANCH.containsKey(e.getKey()))
                        .map(e -> e.getKey() + ", through " + e.getValue()))
                .as("a branch that records a change and passes no gated method: gate it, or list it in"
                        + " UNGATED_BRANCH with the reason")
                .isEmpty();
        assertThat(past.keySet()).as("a listed branch that is gated or gone").containsAll(UNGATED_BRANCH.keySet());
    }

    /** The methods that open an audit row and are reached past the gate and its work, each with the calls to it. */
    private static Map<String, String> recordersPastTheGate(
            JavaMethod start, Set<String> gated, Set<JavaCodeUnit> work) {
        Map<String, String> recorders = new TreeMap<>();
        Deque<JavaCodeUnit> pending = new ArrayDeque<>(List.of(start));
        Map<JavaCodeUnit, String> paths = new HashMap<>(Map.of(start, start.getName()));
        while (!pending.isEmpty()) {
            JavaCodeUnit unit = pending.poll();
            if (unit.getMethodCallsFromSelf().stream()
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(AuditService.class)
                            && call.getName().equals("begin"))) {
                recorders.putIfAbsent(unit.getOwner().getSimpleName() + "." + unit.getName(), paths.get(unit));
            }
            List<JavaCodeUnit> next = new ArrayList<>(lambdasOf(unit));
            accessesOf(unit).forEach(access -> next.addAll(targetsOf(access)));
            for (JavaCodeUnit callee : next) {
                boolean covered =
                        work.contains(callee) || (callee instanceof JavaMethod method && gated.contains(id(method)));
                if (!covered && paths.putIfAbsent(callee, paths.get(unit) + " > " + callee.getName()) == null) {
                    pending.add(callee);
                }
            }
        }
        return recorders;
    }

    /**
     * What an approver, a provider and the held-operations table see of a request is its parameters with the redacted
     * paths masked, so a text field that is named like a credential and is not on that list is shown to all of them.
     */
    @Test
    void everyCredentialAmongTheParametersIsRedacted() {
        Set<String> shown = new TreeSet<>();
        for (GatedOperation<?> operation : operations) {
            Set<String> credentials = new TreeSet<>();
            credentialsOf(operation.paramsType(), "", new HashSet<>(), credentials);
            credentials.stream()
                    .filter(path -> operation.redactedPaths().stream()
                            .noneMatch(redacted -> path.equals(redacted) || path.startsWith(redacted + "/")))
                    .forEach(path -> shown.add(operation.type() + " " + path));
        }

        assertThat(shown)
                .as("a parameter named like a credential that approvers would read: add it to redactedPaths, or to"
                        + " NOT_SECRET with the reason")
                .isSubsetOf(NOT_SECRET.keySet());
    }

    /** The JSON Pointers of the text fields under {@code type} whose name says credential. */
    private static void credentialsOf(Class<?> type, String path, Set<Class<?>> above, Set<String> found) {
        if (type.isInterface()) {
            JsonSubTypes subtypes = type.getAnnotation(JsonSubTypes.class);
            if (subtypes != null) {
                for (JsonSubTypes.Type subtype : subtypes.value()) {
                    credentialsOf(subtype.value(), path, above, found);
                }
            }
            return;
        }
        if (!type.isRecord() || !above.add(type)) {
            return;
        }
        for (RecordComponent component : type.getRecordComponents()) {
            String at = path + "/" + component.getName();
            if (component.getType() == String.class) {
                if (SecretRedactor.isCredentialKey(component.getName())) {
                    found.add(at);
                }
            } else if (Map.class.isAssignableFrom(component.getType())) {
                found.add(at); // its keys are not known here, so it is redacted or listed
            } else if (Collection.class.isAssignableFrom(component.getType())
                    && component.getGenericType() instanceof ParameterizedType list
                    && list.getActualTypeArguments()[0] instanceof Class<?> item) {
                credentialsOf(item, at + "/*", above, found);
            } else {
                credentialsOf(component.getType(), at, above, found);
            }
        }
        above.remove(type);
    }

    private static List<JavaMethod> gatedMethods() {
        return CLASSES.stream()
                .flatMap(c -> c.getMethods().stream())
                .filter(m -> m.isAnnotatedWith(Gated.class))
                .toList();
    }

    private static List<JavaMethod> endpoints() {
        return CLASSES.stream()
                .filter(c -> c.isAnnotatedWith(RestController.class))
                .flatMap(c -> c.getMethods().stream())
                .filter(m -> m.getAnnotations().stream()
                        .anyMatch(a -> MAPPINGS.contains(a.getRawType().getName())))
                .toList();
    }

    private static boolean isMutation(JavaMethod endpoint) {
        return endpoint.getAnnotations().stream()
                .anyMatch(a -> MUTATIONS.contains(a.getRawType().getName()));
    }

    private static boolean callsTheGate(JavaMethod method) {
        return bodyOf(method).stream()
                .flatMap(unit -> unit.getMethodCallsFromSelf().stream())
                .anyMatch(call -> call.getTargetOwner().isAssignableTo(OperationGate.class)
                        && call.getName().equals("run"));
    }

    /** Whether one of {@code targets} (by {@link #id}) is reached from {@code start}. */
    private static boolean reaches(JavaMethod start, Set<String> targets) {
        Deque<JavaCodeUnit> pending = new ArrayDeque<>(List.of(start));
        Set<JavaCodeUnit> seen = new HashSet<>(pending);
        while (!pending.isEmpty()) {
            JavaCodeUnit unit = pending.poll();
            if (unit != start && unit instanceof JavaMethod method && targets.contains(id(method))) {
                return true;
            }
            for (JavaAccess<?> access : accessesOf(unit)) {
                for (JavaCodeUnit callee : targetsOf(access)) {
                    if (seen.add(callee)) {
                        pending.add(callee);
                    }
                }
            }
            for (JavaCodeUnit lambda : lambdasOf(unit)) {
                if (seen.add(lambda)) {
                    pending.add(lambda);
                }
            }
        }
        return false;
    }

    /** The method and the lambdas written in it, which javac compiles to methods of their own. */
    private static List<JavaCodeUnit> bodyOf(JavaCodeUnit method) {
        List<JavaCodeUnit> body = new ArrayList<>(List.of(method));
        for (int i = 0; i < body.size(); i++) {
            body.addAll(lambdasOf(body.get(i)));
        }
        return body;
    }

    private static List<JavaCodeUnit> lambdasOf(JavaCodeUnit unit) {
        return unit.getOwner().getMethods().stream()
                .filter(m -> m.getName().startsWith("lambda$" + unit.getName() + "$"))
                .map(JavaCodeUnit.class::cast)
                .toList();
    }

    private static List<JavaAccess<?>> accessesOf(JavaCodeUnit unit) {
        List<JavaAccess<?>> accesses = new ArrayList<>(unit.getMethodCallsFromSelf());
        accesses.addAll(unit.getMethodReferencesFromSelf());
        return accesses;
    }

    /** The code a call can run: the method itself, and what implements it when it is declared abstractly. */
    private static List<JavaCodeUnit> targetsOf(JavaAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        // An operation's replay calls the gated method again, after an approval and never inside a request.
        if (!owner.getName().startsWith(BASE) || owner.isAssignableTo(GatedOperation.class)) {
            return List.of();
        }
        List<JavaClass> types = new ArrayList<>(List.of(owner));
        types.addAll(owner.getAllSubclasses());
        List<JavaCodeUnit> targets = new ArrayList<>();
        for (JavaClass type : types) {
            type.getMethods().stream()
                    .filter(m -> m.getName().equals(access.getName()))
                    .forEach(targets::add);
        }
        return targets;
    }

    private static String id(JavaMethod method) {
        return method.getOwner().getName().substring(BASE.length()) + "." + method.getName();
    }
}
