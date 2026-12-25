package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.messaging.BulkOutcome;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.messaging.MessageAction.Delete;
import io.github.sudoitir.openbroker.messaging.MessageAction.Move;
import io.github.sudoitir.openbroker.messaging.MessageAction.Retry;
import io.github.sudoitir.openbroker.messaging.MessageField;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.openbroker.operation.Estimate;
import io.github.sudoitir.openbroker.operation.EtagBasis;
import io.github.sudoitir.openbroker.operation.OperationResult;
import io.github.sudoitir.openbroker.operation.PreconditionEnforcement;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageDeleteParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageExpireParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageMoveParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageRetryParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.QueuePurgeParams;
import io.github.sudoitir.rahdar.feature.messages.MessageService.Outcome;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.MessageActionRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageDetailView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessagePageView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageSummaryView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.PartitionResume;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard.Requirement;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BodyDecoder.Compression;
import io.github.sudoitir.rahdar.platform.broker.BodyEncoding;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.BrowsePage;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import io.github.sudoitir.rahdar.platform.broker.BulkResult;
import io.github.sudoitir.rahdar.platform.broker.IdentityBasis;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.ManagementRefusal;
import io.github.sudoitir.rahdar.platform.broker.MessageExpiry;
import io.github.sudoitir.rahdar.platform.broker.MessageKind;
import io.github.sudoitir.rahdar.platform.broker.MessageLookup;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.WholeClusterOperations;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import io.github.sudoitir.rahdar.support.Unanswered;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Message browse and the destructive message operations with the broker and persistence stubbed: how a
 * queue is resolved onto a node, what each operation asks the broker for, and what is audited as it goes.
 */
class MessageServiceTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE_A = UUID.randomUUID();
    private static final UUID NODE_B = UUID.randomUUID();
    private static final String ETAG = "W/\"orders@b\"";

    private final QueueLocator locator = mock(QueueLocator.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final MessageExpiry expiry = mock(MessageExpiry.class);
    private final AuditService audit = mock(AuditService.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final SseHub hub = mock(SseHub.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ContentPolicy policy = mock(ContentPolicy.class);
    private final ClearViewAudit clearViews = mock(ClearViewAudit.class);
    private final OperationGate gate = mock(OperationGate.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final WholeClusterOperations wholeCluster = mock(WholeClusterOperations.class);
    private final LogBounds logBounds = mock(LogBounds.class);
    private final DeadLetterQueues deadLetterQueues = mock(DeadLetterQueues.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final ClusterNode nodeA = node(NODE_A, "node-a", "http://a/jolokia", "tcp://a", true);
    private final ClusterNode nodeB = node(NODE_B, "node-b", "http://b/jolokia", "tcp://b", true);

    private MessageService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        // No provider is armed: the gate runs every action as it is.
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
        service = new MessageService(
                locator,
                directory,
                messages,
                expiry,
                audit,
                actors,
                settings,
                hub,
                access,
                policy,
                clearViews,
                gate,
                extensions,
                new WholeClusterPurge(wholeCluster),
                mock(LogFilterScan.class),
                new MessageProperties(5000, java.time.Duration.ofSeconds(1)),
                mock(ClusterKinds.class),
                deadLetterQueues);
        when(locator.locate(CLUSTER, "target"))
                .thenReturn(List.of(new QueueLocation(NODE_A, "target", "target", "ANYCAST", 1L)));
        when(locator.locate(CLUSTER, "t")).thenReturn(List.of(new QueueLocation(NODE_A, "t", "t", "ANYCAST", 1L)));
        when(locator.locate(CLUSTER, "orders"))
                .thenReturn(List.of(
                        new QueueLocation(NODE_A, "orders", "orders.addr", "ANYCAST", 5L),
                        new QueueLocation(NODE_B, "orders", "orders.addr", "ANYCAST", 50L)));
        when(directory.nodes(CLUSTER)).thenReturn(List.of(nodeA, nodeB));
        when(actors.resolve()).thenReturn(new Actor("alice", "127.0.0.1", "req", null));
        when(audit.begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(event);
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(100);
        when(messages.identity(eq(CLUSTER), any(UUID.class), anyString())).thenReturn(ETAG);
        when(messages.queueId(eq(CLUSTER), anyString()))
                .thenAnswer(i -> ResourceId.of("artemis.queue", i.<String>getArgument(1)));
        when(policy.context(eq(CLUSTER), anyString(), anyString()))
                .thenReturn(GovernContext.masked(CLUSTER, "orders.addr"));
        when(policy.govern(any(), any())).thenAnswer(invocation -> {
            MessageContent content = invocation.getArgument(1);
            return new GovernedMessage(
                    content.headers(), content.properties(), content.body(), List.of(), List.of(), Map.of(), 1);
        });
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static ClusterNode node(UUID id, String name, String jolokia, String core, boolean active) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(id);
        when(node.getName()).thenReturn(name);
        when(node.getManagementUrl()).thenReturn(jolokia);
        when(node.getDataUrl()).thenReturn(core);
        when(node.getActive()).thenReturn(active);
        return node;
    }

    private static BrowsedMessage message(long id, String body, BodyEncoding encoding) {
        return new BrowsedMessage(
                String.valueOf(id),
                3,
                true,
                4,
                1_000L,
                0L,
                body == null ? 0 : body.length(),
                "group-1",
                "corr-1",
                "reply",
                "user-1",
                body,
                encoding,
                Compression.NONE,
                "application/json",
                false,
                null,
                Map.of("tenant", "acme"),
                Map.of("attempt", 2L),
                Map.of("seq", 9L),
                Map.of("ratio", 0.5),
                Map.of("urgent", true));
    }

    private void browses(List<BrowsedMessage> served) {
        when(messages.browse(eq(CLUSTER), any(UUID.class), anyString(), anyInt(), anyInt(), any()))
                .thenReturn(new BrowsePage(served, 42L, null));
    }

    /** What the broker reports for an action over the busiest node's queue. */
    private static BulkOutcome done(long count) {
        return BulkOutcome.of(count);
    }

    // ---- browse and detail ------------------------------------------------------

    @Test
    void everyPerRecordActionOnALogIsRefusedWithTheSystemsReasonBeforeAnyBrokerCall() {
        when(messages.unavailableBecause(eq(CLUSTER), anyString()))
                .thenReturn(Optional.of("A partitioned log is append-only."));

        MessageActionRequest one = ids(1L);
        for (MessageAction action : MessageAction.values()) {
            for (boolean dryRun : new boolean[] {true, false}) {
                assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, action, one, dryRun, false))
                        .isInstanceOf(ConflictException.class)
                        .hasMessageContaining("append-only");
            }
        }

        verify(messages, never()).count(any(), any(), any(), any());
        verify(access, never()).requireAll(any(), any());
    }

    @Test
    void browseReadsTheBusiestNode() {
        browses(List.of(message(1, "hello", BodyEncoding.TEXT)));

        MessagePageView page = service.browse(CLUSTER, "orders", null, "priority > 3", 2, 500);

        // Both nodes are live and hold the queue; the one holding more messages is the one that is opened.
        verify(messages).browse(CLUSTER, NODE_B, "orders", 2, MessageService.BROKER_PAGE_CAP, "priority > 3");
        assertThat(page.node()).isEqualTo(NODE_B);
        assertThat(page.count()).isEqualTo(42L);
        assertThat(page.page()).isEqualTo(2);
        assertThat(page.pageSize()).isEqualTo(MessageService.BROKER_PAGE_CAP);
        assertThat(page.data()).singleElement().satisfies(row -> {
            assertThat(row.position()).isEqualTo("1");
            assertThat(row.groupId()).isEqualTo("group-1");
            assertThat(row.correlationId()).isEqualTo("corr-1");
            assertThat(row.bodyPreview()).isEqualTo("hello");
            assertThat(row.propertyCount()).isEqualTo(5);
        });
        verify(clearViews).recordClear(any(), eq("SUBSCRIPTION"), eq("orders"), anyList());
    }

    @Test
    void aRequestedNodeIsTheOneBrowsed() {
        browses(List.of());

        MessagePageView page = service.browse(CLUSTER, "orders", NODE_A, null, 1, 50);

        verify(messages).browse(CLUSTER, NODE_A, "orders", 1, 50, null);
        assertThat(page.node()).isEqualTo(NODE_A);
        assertThat(page.data()).isEmpty();
    }

    @Test
    void aLongBodyIsCutToAPreview() {
        browses(List.of(message(1, "x".repeat(500), BodyEncoding.TEXT)));

        assertThat(service.browse(CLUSTER, "orders", null, null, 1, 50)
                        .data()
                        .get(0)
                        .bodyPreview())
                .hasSize(200);
    }

    @Test
    void aMessageWithNoBodyHasNoPreview() {
        browses(List.of(message(1, null, BodyEncoding.TEXT)));

        assertThat(service.browse(CLUSTER, "orders", null, null, 1, 50)
                        .data()
                        .get(0)
                        .bodyPreview())
                .isNull();
    }

    @Test
    void detailFindsOneMessageAndListsItsTypedProperties() {
        browses(List.of(message(1, "a", BodyEncoding.TEXT), message(2, "b", BodyEncoding.BASE64)));

        MessageDetailView detail = service.detail(CLUSTER, "orders", "2", null, null);

        assertThat(detail.position()).isEqualTo("2");
        assertThat(detail.bodyEncoding()).isEqualTo("BASE64");
        assertThat(detail.bodyCompression()).isNull();
        assertThat(detail.body()).isEqualTo("b");
        assertThat(detail.contentType()).isEqualTo("application/json");
        assertThat(detail.userId()).isEqualTo("user-1");
        assertThat(detail.stringProperties()).containsEntry("tenant", "acme");
        assertThat(detail.intProperties()).containsEntry("attempt", 2L);
        assertThat(detail.longProperties()).containsEntry("seq", 9L);
        assertThat(detail.doubleProperties()).containsEntry("ratio", 0.5);
        assertThat(detail.booleanProperties()).containsEntry("urgent", true);
        verify(clearViews).recordClear(any(), eq("MESSAGE"), eq("orders/2"), anyList());
    }

    @Test
    void aMaskedPropertyIsListedWithTheStringsWhateverItsOriginalType() {
        browses(List.of(message(1, "a", BodyEncoding.TEXT)));
        Mockito.doAnswer(invocation -> {
                    Map<String, Object> properties = new LinkedHashMap<>();
                    properties.put("attempt", "[redacted]");
                    properties.put("nothing", null);
                    properties.put("seq", 9L);
                    properties.put("stray", 5L);
                    return new GovernedMessage(Map.of(), properties, "a", List.of(), List.of(), Map.of(), 1);
                })
                .when(policy)
                .govern(any(), any());

        MessageDetailView detail = service.detail(CLUSTER, "orders", "1", null, null);

        assertThat(detail.stringProperties())
                .containsEntry("attempt", "[redacted]")
                .containsEntry("nothing", "null");
        assertThat(detail.longProperties()).containsEntry("seq", 9L);
        // A number the broker did not report under either integer map is not guessed at.
        assertThat(detail.stringProperties()).containsEntry("stray", "5");
    }

    @Test
    void aBytesMessageReadAsCompressedTextIsDetailedAsTextWithItsCompression() {
        BrowsedMessage m = message(3, "{\"a\":1}", BodyEncoding.TEXT);
        BrowsedMessage gzipped = new BrowsedMessage(
                m.messageId(),
                4,
                m.durable(),
                m.priority(),
                m.timestamp(),
                m.expiration(),
                m.size(),
                m.groupId(),
                m.correlationId(),
                m.replyTo(),
                m.userId(),
                m.body(),
                BodyEncoding.TEXT,
                Compression.GZIP,
                m.contentType(),
                false,
                null,
                m.stringProperties(),
                m.intProperties(),
                m.longProperties(),
                m.doubleProperties(),
                m.booleanProperties());
        browses(List.of(gzipped));

        MessageDetailView detail = service.detail(CLUSTER, "orders", "3", null, null);

        assertThat(detail.type()).isEqualTo(4);
        assertThat(detail.bodyEncoding()).isEqualTo("TEXT");
        assertThat(detail.bodyCompression()).isEqualTo("gzip");
        assertThat(detail.body()).isEqualTo("{\"a\":1}");
        // Text, so the content policy masks it field by field instead of withholding it as binary.
        assertThat(MessageService.content(gzipped).base64()).isFalse();
        assertThat(service.detail(CLUSTER, "orders", "3", null, null).withheld())
                .isEmpty();
    }

    @Test
    void detailReadsThePageTheMessageWasListedOn() {
        when(messages.browse(CLUSTER, NODE_A, "orders", 3, 50, "a = 1"))
                .thenReturn(new BrowsePage(List.of(message(120, "deep", BodyEncoding.TEXT)), 250L, null));

        MessageDetailView detail = service.detail(CLUSTER, "orders", "120", NODE_A, "a = 1", 3, 50);

        assertThat(detail.body()).isEqualTo("deep");
        verify(messages).browse(CLUSTER, NODE_A, "orders", 3, 50, "a = 1");
        Mockito.verifyNoMoreInteractions(messages);
        verify(access).requireResource(CLUSTER, ResourceRef.subscription("orders"), MessagePermissions.MESSAGE_READ);
        verify(clearViews).recordClear(any(), eq("MESSAGE"), eq("orders/120"), anyList());
    }

    @Test
    void detailNeverReadsMoreThanOnePageOfTheBroker() {
        browses(List.of(message(120, "deep", BodyEncoding.TEXT)));

        service.detail(CLUSTER, "orders", "120", NODE_A, null, 2, 500);

        verify(messages).browse(CLUSTER, NODE_A, "orders", 2, MessageService.BROKER_PAGE_CAP, null);
    }

    @Test
    void detailAsksForTheOneMessageWhereTheSystemSelectsByIdWhereverItLies() {
        MessageLookup byId = mock(MessageLookup.class);
        when(byId.selectorOf("120")).thenReturn("JMSMessageID = '120'");
        when(extensions.forCluster(CLUSTER, MessageLookup.class)).thenReturn(Optional.of(byId));
        when(messages.browse(CLUSTER, NODE_A, "orders", 1, 1, "JMSMessageID = '120'"))
                .thenReturn(new BrowsePage(List.of(message(120, "deep", BodyEncoding.TEXT)), null, null));

        assertThat(service.detail(CLUSTER, "orders", "120", NODE_A, "a = 1", 3, 50)
                        .body())
                .isEqualTo("deep");
        verify(messages).browse(CLUSTER, NODE_A, "orders", 1, 1, "JMSMessageID = '120'");
        Mockito.verifyNoMoreInteractions(messages);
    }

    @Test
    void aRowSaysThatItsPreviewIsOnlyTheStartOfTheBody() {
        browses(List.of(
                message(1, "x".repeat(MessageService.PREVIEW_CHARS), BodyEncoding.TEXT),
                message(2, "x".repeat(MessageService.PREVIEW_CHARS + 1), BodyEncoding.TEXT),
                message(3, null, BodyEncoding.TEXT)));

        assertThat(service.browse(CLUSTER, "orders", null, null, 1, 50).data())
                .extracting(MessageSummaryView::bodyTruncated)
                .containsExactly(false, true, false);
    }

    @Test
    void detailOfAnAbsentMessageIs404() {
        browses(List.of(message(1, "a", BodyEncoding.TEXT)));

        assertThatThrownBy(() -> service.detail(CLUSTER, "orders", "99", null, null))
                .isInstanceOf(NotFoundException.class);
    }

    // ---- resolving a queue ----------------------------------------------------------

    @Test
    void anUnknownQueueIs404() {
        when(locator.locate(CLUSTER, "nope")).thenReturn(List.of());

        assertThatThrownBy(() -> service.resolve(CLUSTER, "nope", null)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aQueueOnlyOnNodesWithoutAManagementUrlIsUnreachable() {
        ClusterNode bare = node(NODE_A, "node-a", null, null, true);
        when(directory.nodes(CLUSTER)).thenReturn(List.of(bare));

        assertThatThrownBy(() -> service.resolve(CLUSTER, "orders", null))
                .isInstanceOfSatisfying(BrokerConnectionException.class, e -> {
                    assertThat(e.kind()).isEqualTo(BrokerConnectionException.Kind.UNREACHABLE);
                    assertThat(e.getMessage()).contains("No manageable node holds queue 'orders'");
                });
    }

    @Test
    void aRequestedNodeThatDoesNotHoldTheQueueIs404() {
        UUID otherNode = UUID.randomUUID();

        assertThatThrownBy(() -> service.resolve(CLUSTER, "orders", otherNode)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aRequestedNodeIsHonouredEvenWhenItHoldsFewerMessages() {
        assertThat(service.resolve(CLUSTER, "orders", NODE_A).node().getId()).isEqualTo(NODE_A);
    }

    @Test
    void withoutARequestedNodeALiveOneIsPreferredOverTheBusiestPassiveOne() {
        ClusterNode passiveBusy = node(NODE_B, "node-b", "http://b/jolokia", "tcp://b", false);
        when(directory.nodes(CLUSTER)).thenReturn(List.of(nodeA, passiveBusy));

        assertThat(service.resolve(CLUSTER, "orders", null).node().getId()).isEqualTo(NODE_A);
    }

    @Test
    void withNoLiveNodeTheBusiestOneIsUsed() {
        ClusterNode passiveA = node(NODE_A, "node-a", "http://a/jolokia", "tcp://a", false);
        ClusterNode passiveB = node(NODE_B, "node-b", "http://b/jolokia", "tcp://b", false);
        when(directory.nodes(CLUSTER)).thenReturn(List.of(passiveA, passiveB));

        assertThat(service.resolve(CLUSTER, "orders", null).node().getId()).isEqualTo(NODE_B);
    }

    // ---- send -----------------------------------------------------------------------------

    private static SendMessageRequest sendRequest() {
        return new SendMessageRequest(MessageKind.TEXT, true, "{}", Map.of("correlationId", "c-1"), Map.of("p", 2));
    }

    @Test
    void aSendDryRunIsAuditedAndNeverReachesTheBroker() {
        Attempt<Outcome> result = service.send(CLUSTER, "orders", null, sendRequest(), true);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.DryRun(1, 100, false, NODE_B)));
        verify(audit).succeed(event, 1);
        verify(messages, never()).sendTo(any(), any(), any(), any());
        verify(hub, never()).publishAbout(any(UUID.class), anyString(), anyCollection(), anyCollection());
    }

    @Test
    void aSendWithAnInvalidPropertyNameIsRefusedBeforeItIsAudited() {
        SendMessageRequest bad =
                new SendMessageRequest(MessageKind.TEXT, true, "{}", Map.of(), Map.of("x-long-name", "v"));

        assertThatThrownBy(() -> service.send(CLUSTER, "orders", null, bad, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'x-long-name'");
        verify(audit, never())
                .begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class));
        verify(messages, never()).sendTo(any(), any(), any(), any());
    }

    @Test
    void aBytesSendWhoseBodyIsNotBase64IsRefusedBeforeItIsAudited() {
        SendMessageRequest bad = new SendMessageRequest(MessageKind.BYTES, true, "not base64!", Map.of(), Map.of());

        assertThatThrownBy(() -> service.send(CLUSTER, "orders", null, bad, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("base64");
        verify(audit, never())
                .begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class));
        verify(messages, never()).sendTo(any(), any(), any(), any());
    }

    @Test
    void aSendWithAnUnknownHeaderIsRefusedBeforeItIsAudited() {
        SendMessageRequest bad = new SendMessageRequest(MessageKind.TEXT, true, "{}", Map.of("h", 1), Map.of());

        assertThatThrownBy(() -> service.send(CLUSTER, "orders", null, bad, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported header 'h'");
        verify(audit, never())
                .begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class));
    }

    @Test
    void aSendGoesToTheQueuesAddressThroughItsNodeAndRefreshesTheQueuesTopic() {
        Attempt<Outcome> result = service.send(CLUSTER, "orders", NODE_A, sendRequest(), false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(1, NODE_A)));
        ArgumentCaptor<OutboundMessage> sent = ArgumentCaptor.forClass(OutboundMessage.class);
        verify(messages).sendTo(eq(CLUSTER), eq(NODE_A), eq(ResourceRef.destination("orders.addr")), sent.capture());
        assertThat(sent.getValue().headers().durable()).contains(true);
        assertThat(sent.getValue().headers().correlationId()).contains("c-1");
        assertThat(sent.getValue().body().bytes().orElseThrow().toByteArray()).isEqualTo("{}".getBytes());
        verify(audit).succeed(event, 1);
        verify(hub).publishAbout(eq(CLUSTER), eq("subscriptions"), anyCollection(), anyCollection());
    }

    @Test
    void aSendToAQueueWithNoAddressGoesStraightToTheQueue() {
        // ActiveMQ Classic's queue has no address: sending to a null destination was a 500.
        when(locator.locate(CLUSTER, "classic.q"))
                .thenReturn(List.of(new QueueLocation(NODE_A, "classic.q", null, "ANYCAST", 3L)));

        Attempt<Outcome> result = service.send(CLUSTER, "classic.q", NODE_A, sendRequest(), false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(1, NODE_A)));
        verify(messages).sendTo(eq(CLUSTER), eq(NODE_A), eq(ResourceRef.subscription("classic.q")), any());
    }

    @Test
    void aSendThatTheBrokerRefusesIsReportedAndAuditedAsFailed() {
        doThrow(new BrokerConnectionException(BrokerConnectionException.Kind.CREDENTIALS_REJECTED, "denied"))
                .when(messages)
                .sendTo(any(), any(), any(), any());

        Attempt<Outcome> result = service.send(CLUSTER, "orders", null, sendRequest(), false);

        assertThat(result)
                .isEqualTo(new Attempt.Failed<Outcome>(BrokerConnectionException.Kind.CREDENTIALS_REJECTED, "denied"));
        // The caller reads the broker's words; the trail does not keep them, because they can quote the message.
        verify(audit).fail(event, "The broker did not take the message. The broker rejected these credentials.");
        verify(hub, never()).publishAbout(any(UUID.class), anyString(), anyCollection(), anyCollection());
    }

    @Test
    void aSendWhoseConfirmationNeverCameBackIsInDoubtNeverSentOrFailed() {
        doThrow(new SendInDoubtException("no confirmation", null))
                .when(messages)
                .sendTo(any(), any(), any(), any());

        Attempt<Outcome> result = service.send(CLUSTER, "orders", null, sendRequest(), false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.InDoubt("no confirmation", NODE_B)));
        verify(audit).inDoubt(event, "no confirmation");
        verify(audit, never()).succeed(any(), anyLong());
        verify(audit, never()).fail(any(), anyString());
    }

    @Test
    void thePublishIsDeferredUntilCommitInsideATransaction() {
        TransactionSynchronizationManager.initSynchronization();

        service.send(CLUSTER, "orders", null, sendRequest(), false);

        verify(hub, never()).publishAbout(any(UUID.class), anyString(), anyCollection(), anyCollection());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(hub).publishAbout(eq(CLUSTER), eq("subscriptions"), anyCollection(), anyCollection());
    }

    // ---- move, retry, delete, expire ----------------------------------------------------------

    private static MessageActionRequest ids(Long... ids) {
        return MessageRequestFixtures.of(List.of(ids), null, null);
    }

    private static MessageActionRequest filter(String filter, String target) {
        return MessageRequestFixtures.of(null, filter, target);
    }

    private void counts(String filter, long count) {
        when(messages.count(CLUSTER, NODE_B, "orders", filter)).thenReturn(count);
    }

    @Test
    void aMoveWithoutATargetIsRefusedAndTheAuditRowClosedAsFailed() {
        var request = ids(1L);

        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.MOVE, request, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("MOVE requires a target queue.");
        verify(audit).fail(event, "MOVE requires a target queue.");
        verify(messages, never()).byIds(any(), any(), any(), anyList(), any());
    }

    @Test
    void aMoveWithABlankTargetIsRefusedToo() {
        var request = MessageRequestFixtures.of(List.of(1L), null, " ");

        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.MOVE, request, false, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aByIdDryRunNeedsNoBrokerCall() {
        Attempt<Outcome> result =
                service.execute(CLUSTER, "orders", null, MessageAction.DELETE, ids(1L, 2L, 3L), true, false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.DryRun(3, 100, false, NODE_B)));
        verify(audit).succeed(event, 3);
        verify(messages, never()).count(any(), any(), any(), any());
        verify(messages, never()).byIds(any(), any(), any(), anyList(), any());
    }

    @Test
    void aByIdDryRunOverTheCapSaysSo() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(2);

        Attempt<Outcome> result =
                service.execute(CLUSTER, "orders", null, MessageAction.EXPIRE, ids(1L, 2L, 3L), true, false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.DryRun(3, 2, true, NODE_B)));
    }

    @Test
    void aByFilterDryRunAsksTheBrokerToCount() {
        counts("priority > 3", 7L);

        Attempt<Outcome> result = service.execute(
                CLUSTER, "orders", null, MessageAction.DELETE, filter("priority > 3", null), true, false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.DryRun(7, 100, false, NODE_B)));
        verify(messages, never()).byFilter(any(), any(), any(), anyString(), any(), any());
    }

    @Test
    void aRetryAllDryRunCountsTheWholeQueue() {
        counts(null, 12L);

        Attempt<Outcome> result = service.execute(
                CLUSTER, "orders", null, MessageAction.RETRY, MessageRequestFixtures.of(null, null, null), true, false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.DryRun(12, 100, false, NODE_B)));
    }

    @Test
    void aRetryAllRetriesEverythingAndRefreshesTheQueues() {
        counts(null, 12L);
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        when(messages.byFilter(CLUSTER, NODE_B, "orders", null, Optional.empty(), new Retry()))
                .thenReturn(done(12));

        Attempt<Outcome> result = service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(null, null, null),
                false,
                false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(12, NODE_B)));
        verify(audit).succeed(event, 12);
        verify(hub).publishAbout(eq(CLUSTER), eq("subscriptions"), anyCollection(), anyCollection());
    }

    @Test
    void byFilterOperationsEachCallTheirOwnBrokerOperation() {
        counts("f", 1L);
        when(messages.byFilter(
                        CLUSTER,
                        NODE_B,
                        "orders",
                        "f",
                        Optional.empty(),
                        new Move(ResourceId.of("artemis.queue", "target"))))
                .thenReturn(done(1));
        when(messages.byFilter(CLUSTER, NODE_B, "orders", "f", Optional.empty(), new Delete()))
                .thenReturn(done(2));
        when(expiry.byFilter(CLUSTER, NODE_B, "orders", "f")).thenReturn(3L);

        assertThat(service.execute(CLUSTER, "orders", null, MessageAction.MOVE, filter("f", "target"), false, false))
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(1, NODE_B)));
        assertThat(service.execute(CLUSTER, "orders", null, MessageAction.DELETE, filter("f", null), false, false))
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(2, NODE_B)));
        assertThat(service.execute(CLUSTER, "orders", null, MessageAction.EXPIRE, filter("f", null), false, false))
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(3, NODE_B)));
    }

    @Test
    void anActionOverTheCapIsRefusedUnlessOverridden() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(5);
        counts("f", 9L);
        when(messages.byFilter(CLUSTER, NODE_B, "orders", "f", Optional.empty(), new Delete()))
                .thenReturn(done(9));

        var request = filter("f", null);

        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.DELETE, request, false, false))
                .isInstanceOf(BulkCapExceededException.class);
        verify(audit).fail(event, "Over the safety cap (9 > 5).");

        assertThat(service.execute(CLUSTER, "orders", null, MessageAction.DELETE, request, false, true))
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(9, NODE_B)));
    }

    @Test
    void byIdOperationsCallTheirOwnBrokerOperation() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        origins("a");
        when(messages.ids(CLUSTER, NODE_B, "orders", fromOrigin("a"))).thenReturn(Set.of("1", "2"));
        when(messages.byIds(eq(CLUSTER), eq(NODE_B), eq("orders"), eq(List.of("1", "2")), any()))
                .thenReturn(done(2));
        when(expiry.byIds(CLUSTER, NODE_B, "orders", List.of("1", "2"))).thenReturn(new BulkResult(2, List.of(), null));

        for (MessageAction action : MessageAction.values()) {
            MessageActionRequest request = MessageRequestFixtures.of(List.of(1L, 2L), null, "target");
            assertThat(service.execute(CLUSTER, "orders", null, action, request, false, false))
                    .as(action.name())
                    .isInstanceOfSatisfying(
                            Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(2, NODE_B)));
        }
    }

    @Test
    void anIdOperationThatStoppedPartWayIsReportedAsPartialNotFailed() {
        ResourceId queue = ResourceId.of("artemis.queue", "orders");
        when(messages.byIds(CLUSTER, NODE_B, "orders", List.of("1", "2", "3"), new Delete()))
                .thenReturn(new BulkOutcome(
                        1,
                        List.of(
                                new MessageRef(queue, Shard.node(NodeId.of("b")), "2"),
                                new MessageRef(queue, Shard.node(NodeId.of("b")), "3")),
                        "connection reset"));

        Attempt<Outcome> result =
                service.execute(CLUSTER, "orders", null, MessageAction.DELETE, ids(1L, 2L, 3L), false, false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value())
                                .isEqualTo(new Outcome.Partial(1, List.of("2", "3"), "connection reset", NODE_B)));
        verify(audit).failPartial(event, 1, "1 of 3 done, 2 not done: connection reset");
        verify(audit, never()).succeed(any(), anyLong());
        verify(hub).publishAbout(eq(CLUSTER), eq("subscriptions"), anyCollection(), anyCollection());
    }

    @Test
    void aBrokerFailureDuringAnActionIsAuditedAndReturned() {
        when(messages.count(any(), any(), anyString(), anyString()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        Attempt<Outcome> result =
                service.execute(CLUSTER, "orders", null, MessageAction.DELETE, filter("f", null), false, false);

        assertThat(result).isEqualTo(new Attempt.Failed<Outcome>(BrokerConnectionException.Kind.UNREACHABLE, "down"));
        verify(audit).fail(event, "down");
    }

    @Test
    void aFilterTheBrokerRejectsClosesTheAuditRowAndRethrows() {
        when(messages.count(any(), any(), anyString(), anyString()))
                .thenThrow(new IllegalArgumentException("bad selector"));

        var request = filter("f", null);

        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.DELETE, request, false, false))
                .isInstanceOf(IllegalArgumentException.class);
        verify(audit).fail(event, "bad selector");
    }

    @Test
    void theAuditParametersNameTheFilterOrTheIdCountAndTheTarget() {
        when(messages.byFilter(any(), any(), anyString(), anyString(), any(), any()))
                .thenReturn(done(0));
        when(messages.byIds(any(), any(), anyString(), anyList(), any())).thenReturn(done(0));

        service.execute(CLUSTER, "orders", null, MessageAction.MOVE, filter("f", "t"), false, false);
        service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.MOVE,
                MessageRequestFixtures.of(List.of(1L, 2L), null, "t"),
                false,
                false);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(audit, times(2))
                .begin(
                        any(),
                        eq("MOVE_MESSAGES"),
                        eq("SUBSCRIPTION"),
                        eq("orders"),
                        eq(CLUSTER),
                        eq(NODE_B),
                        params.capture(),
                        eq(false));
        assertThat(params.getAllValues().get(0)).containsEntry("filter", "f").containsEntry("target", "t");
        assertThat(params.getAllValues().get(1)).containsEntry("ids", 2).containsEntry("target", "t");
    }

    // ---- purge --------------------------------------------------------------------------------

    @Test
    void aPurgeDryRunEstimatesFromTheQueueDepth() {
        counts(null, 150L);

        Attempt<Outcome> result = service.purge(CLUSTER, "orders", null, true, false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isEqualTo(new Outcome.DryRun(150, 100, true, NODE_B)));
        verify(messages, never()).purge(any(), any(), any());
    }

    @Test
    void aPurgeOverTheCapNeedsAnOverride() {
        counts(null, 150L);
        when(messages.purge(CLUSTER, NODE_B, "orders")).thenReturn(150L);

        assertThatThrownBy(() -> service.purge(CLUSTER, "orders", null, false, false))
                .isInstanceOf(BulkCapExceededException.class);
        verify(audit).fail(event, "Over the safety cap (150 > 100).");
        verify(messages, never()).purge(any(), any(), any());

        assertThat(service.purge(CLUSTER, "orders", null, false, true))
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(150, NODE_B)));
        verify(hub).publishAbout(eq(CLUSTER), eq("subscriptions"), anyCollection(), anyCollection());
    }

    @Test
    void aPurgeUnderTheCapRunsAndAuditsTheRemovedCount() {
        counts(null, 3L);
        when(messages.purge(CLUSTER, NODE_B, "orders")).thenReturn(3L);

        service.purge(CLUSTER, "orders", null, false, false);

        verify(audit).succeed(event, 3);
    }

    @Test
    void aPurgeThatCannotReachTheBrokerIsAuditedAndReturned() {
        when(messages.count(any(), any(), anyString(), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        assertThat(service.purge(CLUSTER, "orders", null, false, false))
                .isEqualTo(new Attempt.Failed<Outcome>(BrokerConnectionException.Kind.UNREACHABLE, "down"));
        verify(audit).fail(event, "down");
    }

    @Test
    void aPurgeTheBrokerRefusesIsAuditedAsFailed() {
        counts(null, 3L);
        when(messages.purge(CLUSTER, NODE_B, "orders"))
                .thenThrow(new ManagementRefusal(ManagementRefusal.Kind.ALREADY, "The queue is gone."));

        assertThatThrownBy(() -> service.purge(CLUSTER, "orders", null, false, false))
                .isInstanceOf(ManagementRefusal.class);

        verify(audit).fail(event, "The queue is gone.");
    }

    // ---- what each operation asks of the caller's access -----------------------------------------------

    private List<Requirement> required() {
        ArgumentCaptor<List<Requirement>> needs = ArgumentCaptor.forClass(List.class);
        verify(access).requireAll(eq(CLUSTER), needs.capture());
        return needs.getValue();
    }

    @Test
    void browsingNeedsMessageReadOnTheQueue() {
        browses(List.of(message(1, "hello", BodyEncoding.TEXT)));

        service.browse(CLUSTER, "orders", null, null, 1, 50);

        verify(access).requireResource(CLUSTER, ResourceRef.subscription("orders"), MessagePermissions.MESSAGE_READ);
    }

    @Test
    void purgingNeedsQueuePurgeOnTheQueueBeforeAnythingIsLookedUp() {
        service.purge(CLUSTER, "orders", null, true, false);

        verify(access)
                .requireResource(CLUSTER, ResourceRef.subscription("orders"), MessagePermissions.SUBSCRIPTION_PURGE);
    }

    @Test
    void sendingNeedsTheQueueToBeReadableAndMessageSendOnItsAddress() {
        service.send(
                CLUSTER,
                "orders",
                null,
                new SendMessageRequest(MessageKind.TEXT, true, "hi", Map.of(), Map.of()),
                true);

        verify(access).requireResource(CLUSTER, ResourceRef.subscription("orders"), Permissions.SUBSCRIPTION_READ);
        verify(access)
                .requireResource(CLUSTER, ResourceRef.destination("orders.addr"), MessagePermissions.MESSAGE_SEND);
    }

    @Test
    void aQueueWhoseAddressTheCallerMayNotUseIsNotFoundToThemNamingNoAddress() {
        doThrow(new NotFoundException("address", "orders.addr"))
                .when(access)
                .requireResource(CLUSTER, ResourceRef.destination("orders.addr"), MessagePermissions.MESSAGE_SEND);

        SendMessageRequest request = new SendMessageRequest(MessageKind.TEXT, true, "hi", Map.of(), Map.of());

        assertThatThrownBy(() -> service.send(CLUSTER, "orders", null, request, true))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("queue orders does not exist.");
    }

    @Test
    void deletingNeedsMessageDeleteOnTheQueue() {
        service.execute(CLUSTER, "orders", null, MessageAction.DELETE, filter("f", null), true, false);

        assertThat(required())
                .containsExactly(
                        new Requirement(ResourceRef.subscription("orders"), MessagePermissions.MESSAGE_DELETE));
    }

    @Test
    void movingNeedsMessageMoveOnTheSourceAndMessageSendOnTheTargetsAddress() {
        when(locator.locate(CLUSTER, "billing"))
                .thenReturn(List.of(new QueueLocation(NODE_A, "billing", "billing.addr", "ANYCAST", 1L)));

        service.execute(CLUSTER, "orders", null, MessageAction.MOVE, filter("f", "billing"), true, false);

        assertThat(required())
                .containsExactly(
                        new Requirement(ResourceRef.subscription("orders"), MessagePermissions.MESSAGE_MOVE),
                        new Requirement(ResourceRef.subscription("billing"), Permissions.SUBSCRIPTION_READ),
                        new Requirement(ResourceRef.destination("billing.addr"), MessagePermissions.MESSAGE_SEND));
    }

    @Test
    void movingToAQueueWithNoAddressNeedsMessageSendOnTheQueueItself() {
        // An ActiveMQ Classic queue has no address: it is sent to directly.
        when(locator.locate(CLUSTER, "classic.target"))
                .thenReturn(List.of(new QueueLocation(NODE_A, "classic.target", null, null, 1L)));

        service.execute(CLUSTER, "orders", null, MessageAction.MOVE, filter("f", "classic.target"), true, false);

        assertThat(required())
                .containsExactly(
                        new Requirement(ResourceRef.subscription("orders"), MessagePermissions.MESSAGE_MOVE),
                        new Requirement(ResourceRef.subscription("classic.target"), Permissions.SUBSCRIPTION_READ),
                        new Requirement(ResourceRef.subscription("classic.target"), MessagePermissions.MESSAGE_SEND));
    }

    @Test
    void aMoveToAQueueNoNodeKnowsIsRefusedAsOneThatMayNotBeReadIsAndNothingIsGuessedFromItsName() {
        NotFoundException unknown = new NotFoundException("A queue or address named in the request does not exist.");
        when(access.unreadableAmongSeveral(CLUSTER)).thenReturn(unknown);

        var filter2 = filter("f", "ghost");
        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.MOVE, filter2, false, false))
                .isSameAs(unknown);
        verify(access, never()).requireAll(any(), any());
        verify(messages, never()).byFilter(any(), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aRetryNeedsMessageSendOnEveryAddressTheDeadLettersCameFrom() {
        origins("a", "b");
        counts(null, 3L);

        service.execute(
                CLUSTER, "orders", null, MessageAction.RETRY, MessageRequestFixtures.of(null, null, null), true, false);

        verify(access)
                .requireAll(
                        CLUSTER,
                        List.of(
                                new Requirement(ResourceRef.destination("a"), MessagePermissions.MESSAGE_SEND),
                                new Requirement(ResourceRef.destination("b"), MessagePermissions.MESSAGE_SEND)));
    }

    @Test
    void aRetryByACallerWhoMaySendAnywhereDoesNotLookAtTheOriginalAddresses() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        counts(null, 3L);

        service.execute(
                CLUSTER, "orders", null, MessageAction.RETRY, MessageRequestFixtures.of(null, null, null), true, false);

        verify(messages, never()).countBy(any(), any(), any(), any());
    }

    @Test
    void aRetryByIdsOfAMessageWithNoOriginalAddressIsSkippedWithAReasonAndNeverCounted() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        origins("a");
        when(messages.ids(CLUSTER, NODE_B, "orders", fromOrigin("a"))).thenReturn(Set.of("1"));
        when(messages.byIds(CLUSTER, NODE_B, "orders", List.of("1"), new Retry()))
                .thenReturn(done(1));

        Attempt<Outcome> result = service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(List.of(1L, 2L), null, null),
                false,
                false);

        assertThat(result)
                .isEqualTo(new Attempt.Ok<Outcome>(new Outcome.Partial(
                        1,
                        List.of("2"),
                        "this message does not say where it came from, so it cannot be retried; move it instead",
                        NODE_B)));
        verify(messages, never()).byIds(CLUSTER, NODE_B, "orders", List.of("1", "2"), new Retry());
    }

    @Test
    void aRetryByIdsOfOnlyMessagesWithNoOriginalAddressCallsNoRetryAtTheBroker() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        origins();

        Attempt<Outcome> result = service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(List.of(7L), null, null),
                false,
                false);

        assertThat(result)
                .isEqualTo(new Attempt.Ok<Outcome>(new Outcome.Partial(
                        0,
                        List.of("7"),
                        "this message does not say where it came from, so it cannot be retried; move it instead",
                        NODE_B)));
        verify(messages, never()).byIds(any(), any(), any(), any(), any());
    }

    private Attempt<Outcome> retryAll() {
        return service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(null, null, null),
                false,
                false);
    }

    /** The dead letters from one address, by id, in no order. */
    private void deadLetters(String origin, long first, long last) {
        Set<String> ids =
                LongStream.rangeClosed(first, last).mapToObj(String::valueOf).collect(Collectors.toSet());
        when(messages.ids(CLUSTER, NODE_B, "orders", fromOrigin(origin))).thenReturn(ids);
    }

    private static List<String> numbers(long first, long last) {
        return LongStream.rangeClosed(first, last).mapToObj(String::valueOf).toList();
    }

    private static Outcome.Partial partial(Attempt<Outcome> attempt) {
        assertThat(attempt).isInstanceOf(Attempt.Ok.class);
        Outcome outcome = ((Attempt.Ok<Outcome>) attempt).value();
        assertThat(outcome).isInstanceOf(Outcome.Partial.class);
        return (Outcome.Partial) outcome;
    }

    @Test
    void aRetryOfEverythingByACallerWhoMayNotSendEverywhereRetriesOnlyTheMessagesFromTheCheckedAddresses() {
        origins("a", "b");
        counts(null, 4L);
        deadLetters("a", 1, 2);
        deadLetters("b", 7, 7);
        when(messages.byIds(CLUSTER, NODE_B, "orders", List.of("1", "2", "7"), new Retry()))
                .thenReturn(done(3));

        assertThat(retryAll()).isEqualTo(new Attempt.Ok<Outcome>(new Outcome.Affected(3, NODE_B)));
        verify(messages, never()).byFilter(any(), any(), any(), any(), any(), any());
        verify(messages, never()).byFilter(any(), any(), any(), any(), any());
    }

    @Test
    void aRetryOfEverythingNamesTheIdsOfTheRequestThatWasNotConfirmed() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(500);
        origins("a", "b");
        counts(null, 120L);
        deadLetters("a", 1, 70);
        deadLetters("b", 71, 120);
        when(messages.byIds(any(), any(), any(), any(), any()))
                .thenReturn(done(50))
                .thenThrow(Unanswered.change());

        Outcome.Partial partial = partial(retryAll());

        assertThat(partial.count()).isEqualTo(50);
        assertThat(partial.unconfirmed()).isEqualTo(numbers(51, 100));
        assertThat(partial.notDone()).isEqualTo(numbers(101, 120));
        verify(audit).inDoubt(eq(event), eq(50L), contains("50 of 120 done, 50 not confirmed, 20 not done"), any());
        verify(audit, never()).succeed(any(), anyLong());
    }

    @Test
    void aRetryOfEverythingThatTheBrokerPartlyLeavesOutIsPartial() {
        origins("a");
        counts(null, 2L);
        deadLetters("a", 1, 2);
        when(messages.byIds(CLUSTER, NODE_B, "orders", List.of("1", "2"), new Retry()))
                .thenReturn(leftOut(1, "2", "gone"));

        assertThat(partial(retryAll()).notDone()).containsExactly("2");
        verify(audit).failPartial(event, 1, "1 of 2 done, 1 not done: gone");
    }

    @Test
    void anUnrestrictedRetryOfEverythingThatTheBrokerPartlyLeavesOutIsPartialEvenWithoutAReason() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        counts(null, 2L);
        when(messages.byFilter(CLUSTER, NODE_B, "orders", null, Optional.empty(), new Retry()))
                .thenReturn(leftOut(1, "2", ""));

        assertThat(partial(retryAll()).error()).isEqualTo("The broker gave no reason.");
        verify(audit, never()).succeed(any(), anyLong());
    }

    private static BulkOutcome leftOut(long done, String id, String reason) {
        ResourceId queue = ResourceId.of("artemis.queue", "orders");
        return new BulkOutcome(done, List.of(new MessageRef(queue, Shard.node(NodeId.of("b")), id)), reason);
    }

    @Test
    void aRetryThatIsRefusedAfterTheFirstRequestSaysWhatItRetriedBefore() {
        origins("a");
        counts(null, 60L);
        deadLetters("a", 1, 60);
        when(messages.byIds(any(), any(), any(), any(), any()))
                .thenReturn(done(50))
                .thenThrow(new ManagementRefusal(ManagementRefusal.Kind.ALREADY, "The queue is gone."));

        assertThat(partial(retryAll()).notDone()).isEqualTo(numbers(51, 60));
        verify(audit).failPartial(event, 50, "50 of 60 done, 10 not done: The queue is gone.");
    }

    @Test
    void aRetryThatLosesTheBrokerBeforeAnythingWasRetriedIsFailed() {
        origins("a");
        counts(null, 2L);
        deadLetters("a", 1, 2);
        when(messages.byIds(any(), any(), any(), any(), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        assertThat(retryAll()).isInstanceOf(Attempt.Failed.class);
        verify(audit).fail(event, "down");
    }

    @Test
    void aRetryThatFailsStillNamesTheMessagesItHadLeftOut() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        origins("a");
        deadLetters("a", 1, 1);
        when(messages.byIds(any(), any(), any(), any(), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        Outcome.Partial partial =
                partial(service.execute(CLUSTER, "orders", null, MessageAction.RETRY, ids(1L, 2L), false, false));

        assertThat(partial.count()).isZero();
        assertThat(partial.notDone()).containsExactly("2", "1");
        assertThat(partial.error()).startsWith("down; this message does not say where it came from");
    }

    @Test
    void aSelectionMovedInMoreThanOneRequestKeepsTheOrderOfItsMessages() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(500);
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(done(50), done(10));

        delete(LongStream.rangeClosed(0, 59).map(i -> 160 - i).toArray());

        InOrder order = Mockito.inOrder(messages);
        order.verify(messages).byIds(CLUSTER, NODE_B, "orders", numbers(101, 150), new Delete());
        order.verify(messages).byIds(CLUSTER, NODE_B, "orders", numbers(151, 160), new Delete());
    }

    @Test
    void idsThatAreNotNumbersKeepTheirOrderAndAnIdNamedTwiceIsAskedOnce() {
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(done(4));

        service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.DELETE,
                new MessageActionRequest(List.of("10", "ID:b", "9", "ID:a", "10"), null, null),
                false,
                false);

        verify(messages).byIds(CLUSTER, NODE_B, "orders", List.of("ID:b", "ID:a", "9", "10"), new Delete());
    }

    @Test
    void aMessageLeftOutDoesNotStopTheRequestsAfterIt() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(500);
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(leftOut(49, "3", "gone"), done(10));

        Outcome.Partial partial = partial(delete(LongStream.rangeClosed(1, 60).toArray()));

        assertThat(partial.count()).isEqualTo(59);
        assertThat(partial.notDone()).containsExactly("3");
    }

    @Test
    void whatIsNotStartedInTimeIsNotDone() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(500);
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(done(50));
        service.idsWithin = Duration.ZERO;

        Outcome.Partial partial = partial(delete(LongStream.rangeClosed(1, 120).toArray()));

        assertThat(partial.count()).isEqualTo(50);
        assertThat(partial.notDone()).isEqualTo(numbers(51, 120));
        assertThat(partial.unconfirmed()).isEmpty();
        assertThat(partial.error()).contains("the rest was not started");
        verify(messages, Mockito.times(1)).byIds(any(), any(), any(), any(), any());
    }

    /** What an approved retry of everything ends with: a replay that returns is recorded as succeeded. */
    private void replayRetryAll() {
        new MessageGatedOperations()
                .messageRetryOperation(service, mock(ClusterEnvironmentIndex.class))
                .replay(new MessageActionParams.MessageRetryParams(
                        CLUSTER, "orders", null, MessageRequestFixtures.of(null, null, null), false));
    }

    @Test
    void anApprovedRetryOfEverythingThatLeavesMessagesBehindDoesNotEndAsDone() {
        origins("a");
        counts(null, 60L);
        deadLetters("a", 1, 60);
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(leftOut(49, "3", "gone"), done(10));

        assertThatThrownBy(this::replayRetryAll)
                .isInstanceOf(MessagesPartlyDoneException.class)
                .hasMessage("59 of 60 done, 1 not done: gone");
    }

    @Test
    void anApprovedActionThatRanOutOfTimeDoesNotEndAsDone() {
        origins("a");
        counts(null, 60L);
        deadLetters("a", 1, 60);
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(done(50));
        service.idsWithin = Duration.ZERO;

        assertThatThrownBy(this::replayRetryAll)
                .isInstanceOf(MessagesPartlyDoneException.class)
                .hasMessageStartingWith("50 of 60 done, 10 not done: This took longer than");
    }

    @Test
    void aRetryOfEverythingThatListedFewerMessagesThanWereCountedSaysThatMoreMayRemain() {
        when(messages.countBy(CLUSTER, NODE_B, "orders", MessageField.header("origin")))
                .thenReturn(Map.of("a", 3L));
        counts(null, 3L);
        deadLetters("a", 1, 2);
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(done(2));

        Outcome.Partial partial = partial(retryAll());

        assertThat(partial.count()).isEqualTo(2);
        assertThat(partial.notDone()).isEmpty();
        assertThat(partial.error()).contains("more messages may remain");
        verify(audit).failPartial(eq(event), eq(2L), contains("2 done: the queue changed"));
        assertThatThrownBy(this::replayRetryAll).isInstanceOf(MessagesPartlyDoneException.class);
    }

    @Test
    void whatARetryReadsBeforeItsFirstRequestDoesNotUseUpItsTime() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(500);
        origins("a");
        counts(null, 100L);
        service.idsWithin = Duration.ofSeconds(1);
        Set<String> ids = Set.copyOf(numbers(1, 100));
        when(messages.ids(CLUSTER, NODE_B, "orders", fromOrigin("a"))).thenAnswer(_ -> {
            Thread.sleep(1_100);
            return ids;
        });
        when(messages.byIds(any(), any(), any(), any(), any())).thenReturn(done(50));

        assertThat(retryAll()).isEqualTo(new Attempt.Ok<Outcome>(new Outcome.Affected(100, NODE_B)));
    }

    @Test
    void anIdNamedTwiceWithNoOriginalAddressIsNamedOnce() {
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        origins();

        Outcome.Partial partial =
                partial(service.execute(CLUSTER, "orders", null, MessageAction.RETRY, ids(7L, 7L), false, false));

        assertThat(partial.notDone()).containsExactly("7");
    }

    @Test
    void aRetryByIdsLeavesOutAMessageThatDidNotComeFromACheckedAddress() {
        origins("a");
        when(messages.ids(CLUSTER, NODE_B, "orders", fromOrigin("a"))).thenReturn(Set.of("1"));
        when(messages.byIds(CLUSTER, NODE_B, "orders", List.of("1"), new Retry()))
                .thenReturn(done(1));

        service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(List.of(1L, 99L), null, null),
                false,
                false);

        verify(messages).byIds(CLUSTER, NODE_B, "orders", List.of("1"), new Retry());
        verify(messages, never()).byIds(CLUSTER, NODE_B, "orders", List.of("1", "99"), new Retry());
    }

    @Test
    void aRetryWhoseOriginsCannotBeReadDoesNotProceed() {
        when(messages.countBy(CLUSTER, NODE_B, "orders", MessageField.header("origin")))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        Attempt<Outcome> result = service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(null, null, null),
                false,
                false);

        assertThat(result).isEqualTo(new Attempt.Failed<Outcome>(BrokerConnectionException.Kind.UNREACHABLE, "down"));
        verify(messages, never()).byFilter(any(), any(), any(), any(String.class), any(), any());
    }

    // ---- the policy's view of a message ----------------------------------------------------------------

    @Test
    void contentCarriesTheIdentifyingHeadersAndEveryTypedProperty() {
        MessageContent content = MessageService.content(message(1, "b", BodyEncoding.BASE64));

        assertThat(content.headers())
                .containsEntry("correlationId", "corr-1")
                .containsEntry("groupId", "group-1")
                .containsEntry("userId", "user-1")
                .containsEntry("replyTo", "reply");
        assertThat(content.properties())
                .containsEntry("tenant", "acme")
                .containsEntry("attempt", 2L)
                .containsEntry("seq", 9L)
                .containsEntry("ratio", 0.5)
                .containsEntry("urgent", true);
        assertThat(content.base64()).isTrue();
        assertThat(content.contentType()).isEqualTo("application/json");
        assertThat(MessageService.content(message(1, "b", BodyEncoding.TEXT)).base64())
                .isFalse();
    }

    // ---- the approval gate ---------------------------------------------------------------------------------

    private Operation gatedOperation() {
        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(gate).run(operation.capture(), any());
        return operation.getValue();
    }

    @Test
    void aDryRunIsNeverGated() {
        counts(null, 4L);

        service.purge(CLUSTER, "orders", null, true, false);
        service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.DELETE,
                MessageRequestFixtures.of(List.of(1L, 2L), null, null),
                true,
                false);

        verify(gate, never()).run(any(), any());
    }

    @Test
    void eachRealActionPassesTheGateAsItsOwnTypeWithTheRequestAsItsParameters() {
        MessageActionRequest request = MessageRequestFixtures.of(List.of(1L, 2L), null, "target");
        when(access.holds(CLUSTER, MessagePermissions.MESSAGE_SEND)).thenReturn(true);
        when(messages.byIds(any(), any(), anyString(), anyList(), any())).thenReturn(done(2));
        when(expiry.byIds(any(), any(), anyString(), anyList())).thenReturn(new BulkResult(2, List.of(), null));

        service.execute(CLUSTER, "orders", null, MessageAction.MOVE, request, false, true);
        service.execute(CLUSTER, "orders", null, MessageAction.RETRY, request, false, true);
        service.execute(CLUSTER, "orders", null, MessageAction.DELETE, request, false, true);
        service.execute(CLUSTER, "orders", null, MessageAction.EXPIRE, request, false, true);

        ArgumentCaptor<Operation> operations = ArgumentCaptor.forClass(Operation.class);
        verify(gate, times(4)).run(operations.capture(), any());
        assertThat(operations.getAllValues())
                .extracting(Operation::params)
                .containsExactly(
                        new MessageMoveParams(CLUSTER, "orders", null, request, true),
                        new MessageRetryParams(CLUSTER, "orders", null, request, true),
                        new MessageDeleteParams(CLUSTER, "orders", null, request, true),
                        new MessageExpireParams(CLUSTER, "orders", null, request, true));
    }

    @Test
    void aPurgePassesTheGateAsAQueuePurge() {
        counts(null, 3L);
        when(messages.purge(CLUSTER, NODE_B, "orders")).thenReturn(3L);

        service.purge(CLUSTER, "orders", null, false, false);

        assertThat(gatedOperation().params()).isEqualTo(new QueuePurgeParams(CLUSTER, "orders", null, null, false));
    }

    @Test
    void aHeldActionTouchesNeitherTheBrokerNorTheAuditTrail() {
        doThrow(new OperationHeldException(UUID.randomUUID(), "Purge queue orders", Instant.now()))
                .when(gate)
                .run(any(), any());

        MessageActionRequest request = MessageRequestFixtures.of(List.of(1L), null, null);

        assertThatThrownBy(() -> service.purge(CLUSTER, "orders", null, false, false))
                .isInstanceOf(OperationHeldException.class);
        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.DELETE, request, false, false))
                .isInstanceOf(OperationHeldException.class);

        verify(messages, never()).purge(any(), any(), any());
        verify(messages, never()).byIds(any(), any(), any(), anyList(), any());
        verify(audit, never())
                .begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class));
    }

    @Test
    void aGatedActionStillAuthorizesFirst() {
        doThrow(new AccessDeniedException("no")).when(access).requireAll(eq(CLUSTER), anyList());

        MessageActionRequest request = MessageRequestFixtures.of(List.of(1L), null, null);

        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.DELETE, request, false, false))
                .isInstanceOf(AccessDeniedException.class);

        verify(gate, never()).run(any(), any());
    }

    @Test
    void whatAnActionReachesIsReadWithoutAnAuditRowAndPinsTheQueuesIdentity() {
        counts("priority > 3", 7L);

        assertThat(service.reach(
                        CLUSTER,
                        "orders",
                        null,
                        MessageAction.DELETE,
                        MessageRequestFixtures.of(null, "priority > 3", null)))
                .isEqualTo(new MessageService.Reach(7, ETAG));
        assertThat(service.reach(
                        CLUSTER,
                        "orders",
                        null,
                        MessageAction.DELETE,
                        MessageRequestFixtures.of(List.of(1L, 2L, 3L), null, null)))
                .isEqualTo(new MessageService.Reach(3, ETAG));
        verify(audit, never())
                .begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class));
    }

    @Test
    void aPurgeReachIsTheQueueDepthAndTheIdentityTheBrokerGivesTheQueueOnItsNode() {
        counts(null, 12L);

        assertThat(service.reachOfPurge(CLUSTER, "orders", null)).isEqualTo(new MessageService.Reach(12, ETAG));
        verify(messages).identity(CLUSTER, NODE_B, "orders");
    }

    private void origins(String... addresses) {
        Map<String, Long> byOrigin = new LinkedHashMap<>();
        for (String address : addresses) {
            byOrigin.put(address, 1L);
        }
        when(messages.countBy(CLUSTER, NODE_B, "orders", MessageField.header("origin")))
                .thenReturn(byOrigin);
    }

    // ---- a partition of a log -------------------------------------------------------------------------

    private static final ResourceId TOPIC = ResourceId.of("kafka.topic", "orders");

    private void logOf(long start, long end, LogPage page) {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.of(CLUSTER, TOPIC, 0)).thenReturn(new LogBounds.Bounds(start, end));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(0), any(), anyInt(), any()))
                .thenReturn(page);
    }

    private static LogPage.LogRecord record(long offset, boolean tombstone) {
        return new LogPage.LogRecord(message(offset, tombstone ? "" : "v" + offset, BodyEncoding.TEXT), tombstone, "k");
    }

    private Position positionOfTheLogRead() {
        ArgumentCaptor<Position> at = ArgumentCaptor.forClass(Position.class);
        verify(messages).browseLog(eq(CLUSTER), eq(TOPIC), eq(0), at.capture(), anyInt(), any());
        return at.getValue();
    }

    private static Position.AtOffsets at(long offset) {
        return atPartition(0, offset);
    }

    private static Position.AtOffsets atPartition(int partition, long offset) {
        return new Position.AtOffsets(Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), offset));
    }

    /** The cursor the console sends back: partition order, with an owed range when the page left one behind. */
    private static String continuation(MessagePageView page) {
        return page.log().resume().stream()
                .sorted(Comparator.comparingInt(PartitionResume::partition))
                .map(MessageServiceTest::placed)
                .collect(Collectors.joining(","));
    }

    private static String placed(PartitionResume item) {
        if (item.pending() != null && !item.pending().isBlank()) {
            String end = item.end() == null ? "" : Long.toString(item.end());
            return item.partition() + ":" + item.offset() + ":" + end + ":" + item.pending();
        }
        if (item.end() != null) {
            return item.partition() + ":" + item.offset() + ":" + item.end();
        }
        return item.partition() + ":" + item.offset();
    }

    private static List<String> positions(MessagePageView page) {
        return page.data().stream()
                .map(row -> row.partition() + ":" + row.position())
                .toList();
    }

    private static long offsetOf(Position position) {
        if (position instanceof Position.AtOffsets at && !at.offsets().isEmpty()) {
            return at.offsets().values().iterator().next();
        }
        return -1;
    }

    /** The records at or after the asked offset, at most {@code size} of them, and nothing at or after {@code end}. */
    private static LogPage slice(Position position, int size, long end, List<LogPage.LogRecord> log) {
        if (!(position instanceof Position.AtOffsets at) || at.offsets().isEmpty() || size <= 0) {
            return new LogPage(List.of(), null);
        }
        long offset = at.offsets().values().iterator().next();
        if (offset >= end) {
            return new LogPage(List.of(), null);
        }
        List<LogPage.LogRecord> records = log.stream()
                .filter(record -> {
                    long id = record.message().offset();
                    return id >= offset && id < end;
                })
                .limit(size)
                .toList();
        if (records.isEmpty()) {
            return new LogPage(List.of(), null);
        }
        long next = records.getLast().message().offset() + 1;
        return new LogPage(records, next < end ? next : null);
    }

    /** A dense log whose timestamp is its offset, so a page follows offset order. */
    private static LogPage dense(Position position, int size, long end) {
        if (!(position instanceof Position.AtOffsets at) || at.offsets().isEmpty() || size <= 0) {
            return new LogPage(List.of(), null);
        }
        long offset = at.offsets().values().iterator().next();
        if (offset >= end) {
            return new LogPage(List.of(), null);
        }
        List<LogPage.LogRecord> records = new ArrayList<>();
        for (long id = offset; records.size() < size && id < end; id++) {
            records.add(timed(id, id + 1));
        }
        long next = offset + records.size();
        return new LogPage(records, next < end ? next : null);
    }

    /** The tail page when the read asked for {@code offset}, and an empty page otherwise. */
    private static LogPage asked(Position position, long offset, Long next, List<LogPage.LogRecord> records) {
        if (!(position instanceof Position.AtOffsets atOffsets)
                || !atOffsets.offsets().containsValue(offset)) {
            return new LogPage(List.of(), null);
        }
        return new LogPage(records, next);
    }

    private static LogPage.LogRecord timed(long offset, long timestamp) {
        return new LogPage.LogRecord(
                new BrowsedMessage(
                        String.valueOf(offset),
                        3,
                        true,
                        4,
                        timestamp,
                        0L,
                        1L,
                        null,
                        null,
                        null,
                        null,
                        "v",
                        BodyEncoding.TEXT,
                        Compression.NONE,
                        null,
                        false,
                        null,
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of()),
                false,
                null);
    }

    // ---- a cluster read as one ------------------------------------------------------------------------

    private static final ResourceId QUEUE = ResourceId.of("rabbitmq.quorum-queue", "orders");
    private static final ResourceId STREAM = ResourceId.of("rabbitmq.stream", "orders");
    private static final ResourceId EXCHANGE = ResourceId.of("rabbitmq.exchange", "orders");

    private Preview purgePreview(long ready, EtagBasis basis) {
        return new Preview(
                List.of(),
                Set.of(),
                new Estimate(Count.estimate(ready), "message"),
                "etag-1",
                basis,
                PreconditionEnforcement.ATOMIC);
    }

    @Test
    void aWholeClusterPurgeDryRunCountsTheReadyMessagesAndSaysWhatItsEtagHolds() {
        when(wholeCluster.preview(eq(CLUSTER), eq(QUEUE), any())).thenReturn(purgePreview(40, EtagBasis.CONFIGURATION));
        when(wholeCluster.basis(any())).thenReturn(IdentityBasis.CONFIGURATION);

        Attempt<Outcome> attempt = service.purge(CLUSTER, QUEUE, true, false);

        assertThat(attempt)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value())
                                .isEqualTo(new Outcome.DryRun(40, 100, false, null, IdentityBasis.CONFIGURATION)));
        verify(wholeCluster, never()).execute(any(), any(), any(), any());
        verify(audit).succeed(event, 40);
    }

    @Test
    void aWholeClusterPurgePassesTheGateWithTheIdAndRunsUnderThePreviewedEtag() {
        when(wholeCluster.preview(eq(CLUSTER), eq(QUEUE), any())).thenReturn(purgePreview(40, EtagBasis.CONFIGURATION));
        when(wholeCluster.execute(eq(CLUSTER), eq(QUEUE), any(), eq("etag-1")))
                .thenReturn(OperationResult.affected(38));

        Attempt<Outcome> attempt = service.purge(CLUSTER, QUEUE, false, false);

        assertThat(gatedOperation().params())
                .isEqualTo(new QueuePurgeParams(CLUSTER, "orders", QUEUE.format(), null, false));
        assertThat(attempt)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isEqualTo(new Outcome.Affected(38, null)));
        verify(audit).succeed(event, 38);
    }

    @Test
    void aWholeClusterPurgeOverTheCapNeedsAnOverride() {
        when(wholeCluster.preview(eq(CLUSTER), eq(QUEUE), any()))
                .thenReturn(purgePreview(150, EtagBasis.CONFIGURATION));

        assertThatThrownBy(() -> service.purge(CLUSTER, QUEUE, false, false))
                .isInstanceOf(BulkCapExceededException.class);

        verify(wholeCluster, never()).execute(any(), any(), any(), any());
        verify(audit).fail(eq(event), anyString());
    }

    @Test
    void aWholeClusterPurgeReachIsTheReadyMessagesAndTheEtagWithItsNote() {
        when(wholeCluster.preview(eq(CLUSTER), eq(QUEUE), any())).thenReturn(purgePreview(40, EtagBasis.CONFIGURATION));
        when(wholeCluster.basis(any())).thenReturn(IdentityBasis.CONFIGURATION);

        MessageService.Reach reach = service.reachOfPurge(CLUSTER, QUEUE);

        assertThat(reach.count()).isEqualTo(40);
        assertThat(reach.identity()).isEqualTo("etag-1");
        assertThat(reach.detail()).contains("does not tell a recreated resource apart");
    }

    @Test
    void aSendToAQueueByIdGoesStraightToItAndAnExchangeTakesTheRoutingKey() {
        SendMessageRequest keyed = new SendMessageRequest(MessageKind.TEXT, true, "{}", Map.of(), Map.of(), "eu");

        service.sendById(CLUSTER, EXCHANGE, ResourceClass.DESTINATION, keyed, false);
        service.sendById(CLUSTER, QUEUE, ResourceClass.SUBSCRIPTION, sendRequest(), false);

        verify(messages).sendById(eq(CLUSTER), eq(EXCHANGE), eq(ResourceClass.DESTINATION), eq("eu"), any());
        verify(messages).sendById(eq(CLUSTER), eq(QUEUE), eq(ResourceClass.SUBSCRIPTION), any(), any());
    }

    @Test
    void aRoutingKeyOnAQueueIsRefusedBeforeAnythingIsSent() {
        SendMessageRequest keyed = new SendMessageRequest(MessageKind.TEXT, true, "{}", Map.of(), Map.of(), "eu");

        assertThatThrownBy(() -> service.sendById(CLUSTER, QUEUE, ResourceClass.SUBSCRIPTION, keyed, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("routing key");

        verify(messages, never()).sendById(any(), any(), any(), any(), any());
    }

    @Test
    void anUnroutedSendIsAuditedAsFailedAndStaysAConflict() {
        doThrow(BrokerFailures.notRouted("orders", "eu")).when(messages).sendById(any(), any(), any(), any(), any());

        var sendMessageRequest = new SendMessageRequest(MessageKind.TEXT, true, "{}", Map.of(), Map.of(), "eu");
        assertThatThrownBy(
                        () -> service.sendById(CLUSTER, EXCHANGE, ResourceClass.DESTINATION, sendMessageRequest, false))
                .isInstanceOf(ConflictException.class);

        verify(audit).fail(eq(event), anyString());
    }

    @Test
    void aDryRunSendByIdTouchesNoBroker() {
        service.sendById(CLUSTER, QUEUE, ResourceClass.SUBSCRIPTION, sendRequest(), true);

        verify(messages, never()).sendById(any(), any(), any(), any(), any());
    }

    @Test
    void aKindTheSystemCannotBrowseIsRefusedWithItsOwnReason() {
        when(messages.unavailableBecause(CLUSTER, "messages.browse", QUEUE))
                .thenReturn(java.util.Optional.of("A quorum queue cannot be read without taking its messages."));

        assertThatThrownBy(() -> service.requireBrowsable(CLUSTER, QUEUE))
                .isInstanceOfSatisfying(ConflictException.class, e -> {
                    assertThat(e.type().slug()).isEqualTo("unavailable-on-kind");
                    assertThat(e.getMessage()).isEqualTo("A quorum queue cannot be read without taking its messages.");
                });
    }

    @Test
    void aStreamIsReadAsOneLogThatNeverHidesAnythingAndSaysReadingRemovesNothing() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.of(CLUSTER, STREAM, 0)).thenReturn(new LogBounds.Bounds(0, 10));
        when(messages.browseLog(eq(CLUSTER), eq(STREAM), eq(0), any(), anyInt(), any()))
                .thenReturn(new LogPage(List.of(record(3, false)), 4L));

        MessagePageView page =
                service.browseStream(CLUSTER, STREAM, 0, MessageService.LogStart.parse(null, null), null, 50);

        assertThat(page.countUnavailable()).isEqualTo("A stream is read by offset; reading never removes a message.");
        assertThat(page.log().uncommittedHidden()).isFalse();
        assertThat(page.log().next()).isEqualTo(4L);
        verify(access).requireResource(CLUSTER, ResourceRef.subscription("orders"), MessagePermissions.MESSAGE_READ);
    }

    @Test
    void anOffsetBeforeTheStartIsReadFromTheStartAndSaysRetentionMovedIt() {
        logOf(100, 200, new LogPage(List.of(record(100, false)), 101L));

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, 0, MessageService.LogStart.parse("offset", "40"), null, 50);

        assertThat(positionOfTheLogRead()).isEqualTo(at(100));
        assertThat(page.log().retentionMoved()).isTrue();
        assertThat(page.log().start()).isEqualTo(100);
        assertThat(page.log().end()).isEqualTo(200);
        assertThat(page.log().next()).isEqualTo(101L);
        assertThat(page.log().uncommittedHidden()).isTrue();
        assertThat(page.hasNext()).isTrue();
        assertThat(page.node()).isNull();
    }

    @Test
    void anOffsetPastTheEndIsAnEmptyPageThatStatesTheEnd() {
        logOf(0, 120, new LogPage(List.of(), null));

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, 0, MessageService.LogStart.parse("offset", "500"), null, 50);

        assertThat(page.data()).isEmpty();
        assertThat(page.log().end()).isEqualTo(120);
        assertThat(page.log().retentionMoved()).isFalse();
        assertThat(page.hasNext()).isFalse();
        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void latestAcrossPartitionsIsTheNewestTailsAndDoesNotContinuePastThem() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(0, 100), 1, new LogBounds.Bounds(0, 200))));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(0), any(), anyInt(), any()))
                .thenAnswer(invocation ->
                        asked(invocation.getArgument(3), 98, null, List.of(timed(98, 10), timed(99, 11))));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(1), any(), anyInt(), any()))
                .thenAnswer(invocation ->
                        asked(invocation.getArgument(3), 198, 200L, List.of(timed(198, 5_000), timed(199, 5_001))));

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("latest", null), null, null, 2);

        assertThat(page.data())
                .extracting(row -> row.partition() + ":" + row.position())
                .containsExactly("1:198", "1:199");
        assertThat(page.data()).extracting(row -> row.timestamp()).containsExactly(5_000L, 5_001L);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.log().resume()).containsExactly(new PartitionResume(0, 98, null));

        MessagePageView older =
                service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("latest", null), "0:98", null, 2);

        assertThat(older.data())
                .extracting(row -> row.partition() + ":" + row.position())
                .containsExactly("0:98", "0:99");
        assertThat(older.data()).allSatisfy(row -> assertThat(row.timestamp()).isLessThan(5_000L));
        assertThat(older.hasNext()).isFalse();
        verify(messages, never()).browseLog(eq(CLUSTER), eq(TOPIC), eq(1), eq(atPartition(1, 200)), anyInt(), any());
    }

    @Test
    void aLatestPageThatSplitsAPartitionContinuesBeforeTheRecordItShowed() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(0, 10), 1, new LogBounds.Bounds(0, 10))));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(0), any(), anyInt(), any()))
                .thenAnswer(
                        invocation -> asked(invocation.getArgument(3), 8, 10L, List.of(timed(8, 10), timed(9, 100))));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(1), any(), anyInt(), any()))
                .thenAnswer(
                        invocation -> asked(invocation.getArgument(3), 8, 10L, List.of(timed(8, 90), timed(9, 5_000))));

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("latest", null), null, null, 2);

        assertThat(page.data())
                .extracting(row -> row.partition() + ":" + row.position())
                .containsExactly("0:9", "1:9");
        assertThat(page.log().resume()).containsExactly(new PartitionResume(0, 8, 9L), new PartitionResume(1, 8, 9L));

        MessagePageView older = service.browseLog(
                CLUSTER, TOPIC, MessageService.LogStart.parse("latest", null), "0:8:9,1:8:9", null, 2);

        assertThat(older.data())
                .extracting(row -> row.partition() + ":" + row.position())
                .containsExactly("0:8", "1:8");
        assertThat(older.data()).allSatisfy(row -> assertThat(row.timestamp()).isLessThan(100L));
        assertThat(older.hasNext()).isFalse();
        assertThat(older.log().resume()).isEmpty();
    }

    @Test
    void anEarlierOffsetThatSortsLaterIsDeliveredOnceAndTheReadContinuesPastTheShownRecord() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(10, 13), 1, new LogBounds.Bounds(5, 8))));
        List<LogPage.LogRecord> partition0 = List.of(timed(10, 0), timed(11, 100), timed(12, 150));
        List<LogPage.LogRecord> partition1 = List.of(timed(5, 200), timed(6, 300), timed(7, 400));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), anyInt(), any(), anyInt(), any()))
                .thenAnswer(invocation -> {
                    int partition = invocation.getArgument(2);
                    return slice(
                            invocation.getArgument(3),
                            invocation.getArgument(4),
                            partition == 0 ? 13 : 8,
                            partition == 0 ? partition0 : partition1);
                });

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("earliest", null), null, null, 2);
        List<String> seen = new ArrayList<>();
        seen.addAll(positions(page));

        assertThat(positions(page)).containsExactly("0:11", "1:5");
        assertThat(page.log().resume())
                .containsExactly(new PartitionResume(0, 12, null, "10"), new PartitionResume(1, 6, null));

        int pages = 1;
        while (page.hasNext()) {
            assertThat(pages).isLessThan(5);
            page = service.browseLog(
                    CLUSTER, TOPIC, MessageService.LogStart.parse("earliest", null), continuation(page), null, 2);
            seen.addAll(positions(page));
            pages++;
        }

        assertThat(seen).containsExactly("0:11", "1:5", "0:12", "1:6", "1:7", "0:10");
        assertThat(page.hasNext()).isFalse();
    }

    /**
     * One partition alternates records that have no timestamp. Page size stays 2. One, three and eight such holes
     * are each delivered once, in timestamp, then partition, then offset order, and a missing timestamp sorts last.
     */
    @Test
    void alternatingMissingTimestampsAreEachDeliveredOnceAcrossOneThreeAndEightHoles() {
        for (int holes : List.of(1, 3, 8)) {
            assertThat(walkAlternatingHoles(holes)).containsExactlyElementsOf(alternatingOrder(holes));
        }
    }

    /** Pages the shipped browse from the earliest record until it ends. A loop fails the page bound. */
    private List<String> walkAlternatingHoles(int holes) {
        List<LogPage.LogRecord> partition0 = alternatingPartition(holes);
        List<LogPage.LogRecord> partition1 = new ArrayList<>();
        for (int index = 0; index <= holes; index++) {
            partition1.add(timed(index, 50L + 50L * index));
        }
        long end0 = 10L + 2L * holes;
        long end1 = holes + 1L;
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(
                        0, new LogBounds.Bounds(10, end0),
                        1, new LogBounds.Bounds(0, end1))));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), anyInt(), any(), anyInt(), any()))
                .thenAnswer(invocation -> {
                    int partition = invocation.getArgument(2);
                    return slice(
                            invocation.getArgument(3),
                            invocation.getArgument(4),
                            partition == 0 ? end0 : end1,
                            partition == 0 ? partition0 : partition1);
                });

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("earliest", null), null, null, 2);
        List<String> seen = new ArrayList<>();
        int pages = 0;
        int cap = partition0.size() + partition1.size() + 2;
        while (true) {
            seen.addAll(positions(page));
            pages++;
            if (!page.hasNext()) {
                break;
            }
            assertThat(pages)
                    .as("holes %s still continuing after %s", holes, seen)
                    .isLessThan(cap);
            page = service.browseLog(
                    CLUSTER, TOPIC, MessageService.LogStart.parse("earliest", null), continuation(page), null, 2);
        }
        assertThat(page.hasNext()).isFalse();
        return seen;
    }

    /** Partition 0: a missing timestamp, then a timestamp, repeated {@code holes} times. Offsets start at 10. */
    private static List<LogPage.LogRecord> alternatingPartition(int holes) {
        List<LogPage.LogRecord> records = new ArrayList<>();
        for (int hole = 0; hole < holes; hole++) {
            records.add(timed(10L + 2L * hole, 0));
            records.add(timed(11L + 2L * hole, 100L + 50L * hole));
        }
        return records;
    }

    /**
     * The order a merged page must show: timestamp, then partition, then offset. A timestamp of zero is missing
     * and sorts last. This is the log, not the page loop.
     */
    private static List<String> alternatingOrder(int holes) {
        record Placed(int partition, long offset, long timestamp) {}
        List<Placed> rows = new ArrayList<>();
        for (LogPage.LogRecord record : alternatingPartition(holes)) {
            rows.add(new Placed(0, record.message().offset(), record.message().timestamp()));
        }
        for (int index = 0; index <= holes; index++) {
            rows.add(new Placed(1, index, 50L + 50L * index));
        }
        rows.sort((left, right) -> {
            boolean leftMissing = left.timestamp() <= 0;
            boolean rightMissing = right.timestamp() <= 0;
            if (leftMissing != rightMissing) {
                return leftMissing ? 1 : -1;
            }
            if (!leftMissing && left.timestamp() != right.timestamp()) {
                return Long.compare(left.timestamp(), right.timestamp());
            }
            int byPartition = Integer.compare(left.partition(), right.partition());
            if (byPartition != 0) {
                return byPartition;
            }
            return Long.compare(left.offset(), right.offset());
        });
        return rows.stream().map(row -> row.partition() + ":" + row.offset()).toList();
    }

    @Test
    void latestDeliversAnOffsetLeftBehindInsideTheTailWithoutReadingPastIt() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(10, 13), 1, new LogBounds.Bounds(0, 3))));
        List<LogPage.LogRecord> partition0 = List.of(timed(10, 0), timed(11, 100), timed(12, 50));
        List<LogPage.LogRecord> partition1 = List.of(timed(0, 80), timed(1, 90), timed(2, 5_000));
        List<String> reads = new ArrayList<>();
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), anyInt(), any(), anyInt(), any()))
                .thenAnswer(invocation -> {
                    int partition = invocation.getArgument(2);
                    Position position = invocation.getArgument(3);
                    int size = invocation.getArgument(4);
                    reads.add(partition + "@" + offsetOf(position) + "x" + size);
                    return slice(position, size, partition == 0 ? 13 : 3, partition == 0 ? partition0 : partition1);
                });

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("latest", null), null, null, 3);

        assertThat(positions(page)).containsExactly("1:1", "0:11", "1:2");
        assertThat(page.log().resume())
                .containsExactly(new PartitionResume(0, 13, 13L, "10.12"), new PartitionResume(1, 0, 1L));

        int firstReads = reads.size();
        MessagePageView older = service.browseLog(
                CLUSTER, TOPIC, MessageService.LogStart.parse("latest", null), continuation(page), null, 3);

        assertThat(positions(older)).containsExactly("0:12", "1:0", "0:10");
        assertThat(positions(older)).doesNotContain("0:11");
        assertThat(older.hasNext()).isFalse();
        assertThat(reads.subList(firstReads, reads.size()))
                .contains("0@10x1", "0@12x1")
                .noneMatch(read -> read.startsWith("0@11") || read.startsWith("0@13"));
    }

    @Test
    void aPendingSpanIsReadAPageAtATime() {
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC)).thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(0, 1_000))));
        List<String> reads = new ArrayList<>();
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), anyInt(), any(), anyInt(), any()))
                .thenAnswer(invocation -> {
                    Position position = invocation.getArgument(3);
                    int size = invocation.getArgument(4);
                    reads.add(offsetOf(position) + "x" + size);
                    return dense(position, size, 1_000);
                });

        service.browseLog(CLUSTER, TOPIC, MessageService.LogStart.parse("earliest", null), "0:500::0-499", null, 2);

        assertThat(reads).containsExactly("0x2", "500x2");
    }

    @Test
    void latestIsTheLastPage() {
        logOf(0, 120, new LogPage(List.of(record(70, false)), null));

        service.browseLog(CLUSTER, TOPIC, 0, MessageService.LogStart.parse("latest", null), null, 50);

        assertThat(positionOfTheLogRead()).isEqualTo(at(70));
    }

    @Test
    void aTimeIsAskedOfTheBrokerAndATombstoneSaysSo() {
        logOf(0, 120, new LogPage(List.of(record(7, true)), null));

        MessagePageView page = service.browseLog(
                CLUSTER, TOPIC, 0, MessageService.LogStart.parse("time", "2026-10-01T00:00:00Z"), null, 50);

        assertThat(positionOfTheLogRead())
                .isEqualTo(new Position.AtTime(java.time.Instant.parse("2026-10-01T00:00:00Z")));
        assertThat(page.data()).singleElement().satisfies(row -> {
            assertThat(row.tombstone()).isTrue();
            assertThat(row.key()).isEqualTo("k");
            assertThat(row.position()).isEqualTo("7");
        });
    }

    @Test
    void aStartTimeInTheFutureIsRefusedWithTheReason() {
        logOf(0, 120, new LogPage(List.of(), null));

        MessageService.LogStart future = MessageService.LogStart.parse("time", "2999-01-01T00:00:00Z");
        assertThatThrownBy(() -> service.browseLog(CLUSTER, TOPIC, 0, future, null, 50))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("in the future");
    }

    @Test
    void anEmptyPageFromATimeSaysWhenThePartitionsLastRecordIs() {
        logOf(0, 120, new LogPage(List.of(), null));
        when(messages.browseLog(eq(CLUSTER), eq(TOPIC), eq(0), eq(at(119)), eq(1), any()))
                .thenReturn(new LogPage(List.of(record(119, false)), null));

        MessagePageView page = service.browseLog(
                CLUSTER, TOPIC, 0, MessageService.LogStart.parse("time", "2026-10-01T00:00:00Z"), null, 50);

        assertThat(page.data()).isEmpty();
        assertThat(page.notice())
                .isEqualTo("No record at or after 2026-10-01T00:00:00Z; the partition's last record is at"
                        + " 1970-01-01T00:00:01Z.");
    }

    @Test
    void aRecordWithNoTimeIsNullNotAnEpochAndAKeyNamesItsEncoding() {
        BrowsedMessage m = message(5, "v", BodyEncoding.TEXT);
        BrowsedMessage untimed = new BrowsedMessage(
                m.messageId(),
                m.type(),
                m.durable(),
                m.priority(),
                0L,
                m.expiration(),
                m.size(),
                m.groupId(),
                m.correlationId(),
                m.replyTo(),
                m.userId(),
                m.body(),
                m.bodyEncoding(),
                m.bodyCompression(),
                m.contentType(),
                false,
                null,
                m.stringProperties(),
                m.intProperties(),
                m.longProperties(),
                m.doubleProperties(),
                m.booleanProperties());
        logOf(
                0,
                120,
                new LogPage(List.of(new LogPage.LogRecord(untimed, false, "/wD+", BodyEncoding.BASE64)), null, false));

        MessagePageView page =
                service.browseLog(CLUSTER, TOPIC, 0, MessageService.LogStart.parse("earliest", null), null, 50);

        assertThat(page.data()).singleElement().satisfies(row -> {
            assertThat(row.timestamp()).isNull();
            assertThat(row.key()).isEqualTo("/wD+");
            assertThat(row.keyEncoding()).isEqualTo("BASE64");
        });
    }

    @Test
    void aFromThatNeedsAValueWithoutOneIsRefused() {
        assertThatThrownBy(() -> MessageService.LogStart.parse("offset", null)).hasMessageContaining("offset");
        assertThatThrownBy(() -> MessageService.LogStart.parse("time", "yesterday"))
                .hasMessageContaining("ISO-8601");
        assertThatThrownBy(() -> MessageService.LogStart.parse("sideways", null))
                .hasMessageContaining("earliest");
    }

    private static MessageFilter fromOrigin(String address) {
        return MessageFilter.portable("header.origin = '" + address + "'");
    }

    @Test
    void aRetryOfAQueueThatIsNotADeadLetterQueueIsRefusedBeforeAnyBrokerCallOrAudit() {
        when(deadLetterQueues.knownNotDeadLetter(CLUSTER, "orders", "orders.addr"))
                .thenReturn(true);

        assertThatThrownBy(() -> service.execute(
                        CLUSTER,
                        "orders",
                        null,
                        MessageAction.RETRY,
                        MessageRequestFixtures.of(null, null, null),
                        false,
                        false))
                .isInstanceOfSatisfying(ConflictException.class, e -> {
                    assertThat(e.type()).isEqualTo(MessagesProblems.RETRY_NOT_DEAD_LETTER);
                    assertThat(e.getMessage())
                            .isEqualTo(
                                    "Retry sends dead letters back where they came from, and orders is not a dead-letter queue.");
                });

        verifyNoInteractions(audit, gate);
    }

    /** Two matched when it was counted against the cap, so two are retried, and never the whole queue. */
    @Test
    void aRetryWithAFilterRetriesTheMessagesThatMatchAndNoMoreThanWereCounted() {
        origins("a");
        counts("orderId = '7'", 2L);
        when(messages.idsMatching(CLUSTER, NODE_B, "orders", "orderId = '7'", 2))
                .thenReturn(new LinkedHashSet<>(List.of("1", "99")));
        when(messages.ids(CLUSTER, NODE_B, "orders", fromOrigin("a"))).thenReturn(Set.of("1", "5"));
        when(messages.byIds(CLUSTER, NODE_B, "orders", List.of("1"), new Retry()))
                .thenReturn(done(1));

        Attempt<Outcome> result = retryMatching(false);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isInstanceOfSatisfying(Outcome.Partial.class, partial -> {
                            assertThat(partial.count()).isEqualTo(1);
                            assertThat(partial.notDone()).containsExactly("99");
                        }));
        verify(messages, never()).byFilter(any(), any(), any(), any(MessageFilter.class), any());
        verify(messages, never()).byFilter(any(), any(), any(), any(), any(), any());
    }

    /** No selection means every message, so a filter that came out empty must not be read as none. */
    @Test
    void aRetryWithAnEmptyFilterOrTwoSelectionsIsRefusedBeforeAnyBrokerCall() {
        var empty = filter(" ", null);
        var both = MessageRequestFixtures.of(List.of(1L), "region = 'eu'", null);

        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.RETRY, empty, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("leave it out");
        assertThatThrownBy(() -> service.execute(CLUSTER, "orders", null, MessageAction.RETRY, both, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not both");
        verify(audit, never())
                .begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class));
    }

    @Test
    void aRetryWithAFilterThatMatchesNothingOrTooMuchTouchesNoMessage() {
        origins("a");
        counts("orderId = '7'", 0L);
        when(messages.idsMatching(CLUSTER, NODE_B, "orders", "orderId = '7'", 0))
                .thenReturn(Set.of());
        assertThat(retryMatching(false)).isEqualTo(new Attempt.Ok<Outcome>(new Outcome.Affected(0, NODE_B)));

        counts("orderId = '7'", 101L);
        assertThatThrownBy(() -> retryMatching(false)).isInstanceOf(BulkCapExceededException.class);
        assertThat(retryMatching(true)).isEqualTo(new Attempt.Ok<Outcome>(new Outcome.DryRun(101, 100, true, NODE_B)));

        verify(messages, never()).byIds(any(), any(), any(), any(), any());
        verify(messages, never()).byFilter(any(), any(), any(), any(), any(), any());
    }

    private Attempt<Outcome> retryMatching(boolean dryRun) {
        return service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.RETRY,
                MessageRequestFixtures.of(null, "orderId = '7'", null),
                dryRun,
                false);
    }

    // ---- a change the broker did not confirm ----------------------------------------------

    private Attempt<Outcome> delete(long... ids) {
        return service.execute(
                CLUSTER,
                "orders",
                null,
                MessageAction.DELETE,
                ids(java.util.Arrays.stream(ids).boxed().toArray(Long[]::new)),
                false,
                false);
    }

    @Test
    void aDeleteTheBrokerDidNotConfirmNamesItsIds() {
        when(messages.byIds(any(), any(), any(), any(), any())).thenThrow(Unanswered.change());

        Outcome.Partial partial = partial(delete(1L));

        assertThat(partial.count()).isZero();
        assertThat(partial.unconfirmed()).containsExactly("1");
        assertThat(partial.notDone()).isEmpty();
        assertThat(partial.error()).contains(Unanswered.ADVICE);
        verify(audit).inDoubt(eq(event), eq(0L), contains(Unanswered.WORDS), any());
        verify(audit, never()).fail(any(), any());
    }

    @Test
    void aDeleteThatNeverLeftIsFailed() {
        when(messages.byIds(any(), any(), any(), any(), any())).thenThrow(Unanswered.notSent());

        assertThat(delete(1L)).isInstanceOf(Attempt.Failed.class);
        verify(audit, never()).inDoubt(any(), anyLong(), any(), any());
    }

    @Test
    void idsOfARequestThatWasNotConfirmedAreNamedApartFromThoseDoneAndNotDone() {
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(500);
        when(messages.byIds(any(), any(), any(), any(), any()))
                .thenReturn(done(50))
                .thenThrow(Unanswered.change());

        Attempt<Outcome> result =
                delete(java.util.stream.LongStream.rangeClosed(1, 120).toArray());

        assertThat(result)
                .isInstanceOfSatisfying(
                        Attempt.Ok.class,
                        ok -> assertThat(ok.value()).isInstanceOfSatisfying(Outcome.Partial.class, partial -> {
                            assertThat(partial.count()).isEqualTo(50);
                            assertThat(partial.unconfirmed())
                                    .hasSize(50)
                                    .startsWith("51")
                                    .endsWith("100");
                            assertThat(partial.notDone()).hasSize(20).startsWith("101");
                        }));
        verify(messages, Mockito.times(2)).byIds(any(), any(), any(), any(), any());
        verify(audit).inDoubt(eq(event), eq(50L), contains("50 of 120 done, 50 not confirmed, 20 not done"), any());
        verify(audit, never()).failPartial(any(), anyLong(), any());
    }

    @Test
    void aPurgeTheBrokerDidNotConfirmIsInDoubtAndOneThatNeverLeftIsFailed() {
        when(messages.purge(CLUSTER, NODE_B, "orders")).thenThrow(Unanswered.change(), Unanswered.notSent());

        assertThat(service.purge(CLUSTER, "orders", null, false, false))
                .isInstanceOfSatisfying(
                        Attempt.Ok.class, ok -> assertThat(ok.value()).isInstanceOf(Outcome.InDoubt.class));
        assertThat(service.purge(CLUSTER, "orders", null, false, false)).isInstanceOf(Attempt.Failed.class);

        verify(audit).inDoubt(eq(event), contains(Unanswered.WORDS));
        verify(audit).fail(event, Unanswered.WORDS);
    }
}
