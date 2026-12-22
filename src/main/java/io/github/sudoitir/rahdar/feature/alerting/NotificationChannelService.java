package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.AlertStateMachine.TransitionKind;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertDeliveryView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ChannelHealthView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ChannelTestRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ChannelTestResultView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.PackedText;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Notification channel CRUD, testing, and the delivery log (ADR-0036, ADR-0105). A channel's
 * secret (a Slack or Teams webhook URL, a webhook signing secret, an SMTP password, a PagerDuty
 * routing key) is AES-GCM at rest via {@link SecretVault} and never
 * returned in plaintext.
 */
@Service
@RequiredArgsConstructor
public class NotificationChannelService {

    private static final String AUDIT_TARGET = "NOTIFICATION_CHANNEL";
    private static final String ALERT_WRITE =
            "@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_WRITE)";

    /** The delivery log's page size ceiling. */
    static final int LOG_MAX = 100;

    private final NotificationChannelRepository channels;
    private final AlertDeliveryRepository deliveries;
    private final AlertRuleChannelRepository ruleChannels;
    private final AuditService audit;
    private final ActorResolver actorResolver;
    private final AlertViewMapper mapper;
    private final SecretVault vault;
    private final List<NotificationSender> senders;
    private final ChannelConfigValidator validator;
    private final AlertPayloads payloads;
    private final ObjectMapper json;
    private final OperationGate gate;
    private final AuditedChange changes;
    private final ApprovalRouteStore approvalRoutes;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_READ)")
    @Transactional(readOnly = true)
    public List<NotificationChannelView> list() {
        Map<UUID, Long> bound = new HashMap<>();
        ruleChannels.boundRuleCounts().forEach(b -> bound.put(b.getChannelId(), b.getRules()));
        Map<UUID, AlertDeliveryEntity> latest = new HashMap<>();
        deliveries.latestPerChannel().forEach(d -> latest.put(d.getChannelId(), d));
        Map<UUID, AlertDeliveryRepository.ChannelDeliveryCounts> counts = new HashMap<>();
        deliveries.countsSince(Instant.now().minus(Duration.ofHours(24))).forEach(c -> counts.put(c.getChannelId(), c));

        return channels.findAllByOrderByName().stream()
                .map(c -> mapper.channel(
                        c, bound.getOrDefault(c.getId(), 0L), health(latest.get(c.getId()), counts.get(c.getId()))))
                .toList();
    }

    /**
     * What the gate holds of adding a channel. The secret is sealed to the channel's id once there is one.
     *
     * @param secret packed, because the gate normalises the text it holds and a secret must stay as it was sent
     */
    record ChannelCreateParams(String name, String kind, String config, String secret, boolean enabled) {

        String plainSecret() {
            return unpacked(secret);
        }

        /** The secret and the addresses are never printed. */
        @Override
        public String toString() {
            return "ChannelCreateParams[name=" + name + ", kind=" + kind + ", enabled=" + enabled + "]";
        }
    }

    /** What the gate holds of changing a channel; {@code secret}, packed, is {@code null} when the stored one stays. */
    record ChannelUpdateParams(
            UUID channelId,
            NotificationChannelFacts before,
            String name,
            String config,
            String secret,
            boolean enabled) {

        String plainSecret() {
            return unpacked(secret);
        }

        /** The secret and the addresses are never printed. */
        @Override
        public String toString() {
            return "ChannelUpdateParams[channelId=" + channelId + ", name=" + name + ", enabled=" + enabled + "]";
        }
    }

    /**
     * What the gate holds of deleting a channel.
     *
     * @param rulesKey names exactly the rules that notify it, and what it is told about approval requests; there can be
     *     too many rules to hold their ids
     */
    record ChannelDeleteParams(UUID channelId, NotificationChannelFacts before, long boundRules, String rulesKey) {}

    /** The rules that notify a channel, by id. */
    private record Notifying(List<UUID> ruleIds) {}

    /** The same for a channel that is also told about approval requests. */
    private record NotifyingAndTelling(List<UUID> ruleIds, ApprovalRoute.Facts approvals) {}

    @PreAuthorize(ALERT_WRITE)
    public NotificationChannelView create(NotificationChannelRequest request) {
        return gatedCreate(planCreate(request));
    }

    @PreAuthorize(ALERT_WRITE)
    public NotificationChannelView update(UUID channelId, NotificationChannelRequest request) {
        return gatedUpdate(planUpdate(channelId, request));
    }

    @PreAuthorize(ALERT_WRITE)
    public void delete(UUID channelId) {
        gatedDelete(planDelete(channelId));
    }

    // ---- for the gate --------------------------------------------------------------------------

    @PreAuthorize(ALERT_WRITE)
    public ChannelCreateParams planCreate(NotificationChannelRequest request) {
        validator.validate(request.kind(), request.config(), request.secret(), false);
        requireNameFree(request.name(), null);
        return new ChannelCreateParams(
                request.name(),
                request.kind(),
                configOf(request),
                packed(secretOf(request.kind(), request.secret())),
                request.enabled());
    }

    @PreAuthorize(ALERT_WRITE)
    public ChannelUpdateParams planUpdate(UUID channelId, NotificationChannelRequest request) {
        NotificationChannelEntity channel = requireChannel(channelId);
        if (!channel.getKind().equals(request.kind())) {
            throw new IllegalArgumentException("kind: a channel's kind cannot be changed; create a new channel");
        }
        validator.validate(request.kind(), request.config(), request.secret(), channel.getSealed() != null);
        requireNameFree(request.name(), channelId);
        return new ChannelUpdateParams(
                channelId,
                NotificationChannelFacts.of(channel),
                request.name(),
                configOf(request),
                packed(secretOf(request.kind(), request.secret())),
                request.enabled());
    }

    @PreAuthorize(ALERT_WRITE)
    public ChannelDeleteParams planDelete(UUID channelId) {
        NotificationChannelEntity channel = requireChannel(channelId);
        Notifying rules = rulesNotifying(channelId);
        return new ChannelDeleteParams(
                channelId, NotificationChannelFacts.of(channel), rules.ruleIds().size(), keyOf(channelId, rules));
    }

    private String keyOf(UUID channelId, Notifying rules) {
        return approvalRoutes
                .find(channelId)
                .map(routed -> SeenState.key(
                        new NotifyingAndTelling(rules.ruleIds(), routed.route().facts())))
                .orElseGet(() -> SeenState.key(rules));
    }

    /** The key of the channel as it is now, for a request that is held: another key refuses it. */
    @PreAuthorize(ALERT_WRITE)
    public String stateNow(ChannelUpdateParams p) {
        requireNameFree(p.name(), p.channelId());
        return SeenState.key(NotificationChannelFacts.of(requireChannel(p.channelId())));
    }

    /** As for a change, and which rules lose the channel is part of what is asked. */
    @PreAuthorize(ALERT_WRITE)
    public String stateNow(ChannelDeleteParams p) {
        return SeenState.key(planDelete(p.channelId()));
    }

    /** A new channel has no state yet; this checks that the request may still be made. */
    @PreAuthorize(ALERT_WRITE)
    public String stateNow(ChannelCreateParams p) {
        validator.validate(p.kind(), p.config(), p.plainSecret(), false);
        requireNameFree(p.name(), null);
        return "absent";
    }

    /** Runs an approved change as its requester, against the channel it was asked for. */
    @PreAuthorize(ALERT_WRITE)
    public void replay(ChannelCreateParams p) {
        validator.validate(p.kind(), p.config(), p.plainSecret(), false);
        requireNameFree(p.name(), null);
        gatedCreate(p);
    }

    @PreAuthorize(ALERT_WRITE)
    public void replay(ChannelUpdateParams p) {
        validator.validate(
                p.before().kind(), p.config(), p.plainSecret(), p.before().sealedAs() != null);
        requireNameFree(p.name(), p.channelId());
        gatedUpdate(p);
    }

    @PreAuthorize(ALERT_WRITE)
    public void replay(ChannelDeleteParams p) {
        gatedDelete(p);
    }

    // ---- the changes ---------------------------------------------------------------------------

    @Gated("notification-channel.create")
    private NotificationChannelView gatedCreate(ChannelCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("CREATE_NOTIFICATION_CHANNEL", p.name(), Map.of("kind", p.kind()));
            return changes.run(event, () -> {
                NotificationChannelEntity channel = new NotificationChannelEntity(p.name(), p.kind(), p.config(), null);
                channel.setEnabled(p.enabled());
                channels.save(channel); // need the generated id before sealing the AAD
                if (p.secret() != null) {
                    seal(channel, p.plainSecret());
                }
                return view(channel);
            });
        });
    }

    @Gated("notification-channel.update")
    private NotificationChannelView gatedUpdate(ChannelUpdateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin(
                    "UPDATE_NOTIFICATION_CHANNEL",
                    p.before().name(),
                    Map.of("kind", p.before().kind(), "enabled", p.enabled()));
            return changes.run(event, () -> {
                NotificationChannelEntity channel = requireUnchanged(p.channelId(), p.before());
                channel.setName(Spelling.keep(p.name(), channel.getName()));
                channel.setConfig(Spelling.keepJson(p.config(), channel.getConfig(), json));
                channel.setEnabled(p.enabled());
                if (p.secret() != null) {
                    seal(channel, p.plainSecret());
                }
                channels.save(channel);
                return view(channel);
            });
        });
    }

    @Gated("notification-channel.delete")
    private void gatedDelete(ChannelDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            AuditEvent event =
                    begin("DELETE_NOTIFICATION_CHANNEL", p.before().name(), Map.of("boundRules", p.boundRules()));
            return changes.run(event, () -> {
                channels.lockForDelete(p.channelId());
                NotificationChannelEntity channel = requireUnchanged(p.channelId(), p.before());
                SeenState.requireSame(p, planDelete(p.channelId()));
                channels.delete(channel); // cascades alert_rule_channel and approval_notice_route
                return p.channelId();
            });
        });
    }

    private AuditEvent begin(String action, String name, Map<String, ?> params) {
        return audit.begin(actorResolver.resolve(), action, AUDIT_TARGET, name, null, null, params, false);
    }

    /** The channel, locked until the change commits, so nobody changes it after this looked. */
    private NotificationChannelEntity requireUnchanged(UUID channelId, NotificationChannelFacts seen) {
        NotificationChannelEntity channel = channels.findWithLockById(channelId)
                .orElseThrow(() -> new NotFoundException("NotificationChannel", channelId));
        SeenState.requireSame(seen, NotificationChannelFacts.of(channel));
        return channel;
    }

    private Notifying rulesNotifying(UUID channelId) {
        return new Notifying(ruleChannels.findByChannelId(channelId).stream()
                .map(AlertRuleChannelEntity::getRuleId)
                .sorted()
                .toList());
    }

    /** @param channelId the channel that may keep the name, or {@code null} for a new one */
    private void requireNameFree(String name, UUID channelId) {
        if (channels.findByName(name).filter(c -> !c.getId().equals(channelId)).isPresent()) {
            throw new ConflictException(
                    AlertingProblems.DUPLICATE_CHANNEL_NAME,
                    "A notification channel named '" + name + "' already exists.");
        }
    }

    private static String configOf(NotificationChannelRequest request) {
        return request.config() != null ? request.config() : "{}";
    }

    /**
     * The secret as it is stored, or {@code null} when none was sent. An address or a key has no space around it, so one
     * that was pasted is dropped; a mail password can, and is stored as it is.
     */
    private static String secretOf(String kind, String sent) {
        if (sent == null || sent.isBlank()) {
            return null;
        }
        return "EMAIL".equals(kind) ? sent : sent.trim();
    }

    private static String packed(String secret) {
        return secret == null ? null : PackedText.pack(secret);
    }

    private static String unpacked(String secret) {
        return secret == null ? null : PackedText.unpack(secret);
    }

    /**
     * Sends one test notification through a saved channel, synchronously — not queued. Never in a transaction: a slow
     * server would outlast it, and the audit entry would be lost with it.
     */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_WRITE)")
    public ChannelTestResultView test(UUID channelId) {
        NotificationChannelEntity channel = requireChannel(channelId);
        return send(channel.getName(), channel.getKind(), channel.getConfig(), storedSecret(channel));
    }

    /**
     * Tests a configuration that need not be saved. A blank secret with a channel id uses that
     * channel's stored secret — only for the same kind, since the secret is sealed to it.
     */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_WRITE)")
    public ChannelTestResultView test(ChannelTestRequest request) {
        boolean hasSecret = request.secret() != null && !request.secret().isBlank();
        NotificationChannelEntity stored = request.channelId() == null ? null : requireChannel(request.channelId());
        if (stored != null && !stored.getKind().equals(request.kind())) {
            throw new IllegalArgumentException("kind: a channel's kind cannot be changed; create a new channel");
        }
        validator.validate(
                request.kind(), request.config(), request.secret(), stored != null && stored.getSealed() != null);
        String secret = hasSecret ? secretOf(request.kind(), request.secret()) : storedSecretOrEmpty(stored);
        String name =
                stored != null ? stored.getName() : "(unsaved " + request.kind().toLowerCase() + " channel)";
        return send(name, request.kind(), request.config() != null ? request.config() : "{}", secret);
    }

    private String storedSecretOrEmpty(NotificationChannelEntity stored) {
        return stored != null ? storedSecret(stored) : "";
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_READ)")
    @Transactional(readOnly = true)
    public PagedView<AlertDeliveryView> deliveries(UUID channelId, ResourceQuery query) {
        requireChannel(channelId);
        return PagedView.of(
                deliveries.findByChannelIdOrderBySeqDesc(channelId, PageRequest.of(query.page() - 1, query.size())),
                this::deliveryView);
    }

    /** Returns a dead delivery to the queue with a fresh attempt budget. 409 for any other state. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_WRITE)")
    @Transactional
    public AlertDeliveryView retry(UUID channelId, long seq) {
        NotificationChannelEntity channel = requireChannel(channelId);
        AlertDeliveryEntity delivery = deliveries
                .findById(seq)
                .filter(d -> d.getChannelId().equals(channelId))
                .orElseThrow(() -> new NotFoundException("AlertDelivery", seq));
        if (!"DEAD".equals(delivery.getState())) {
            throw new ConflictException(
                    AlertingProblems.DELIVERY_NOT_DEAD,
                    "Delivery " + seq + " is " + delivery.getState()
                            + "; only a permanently failed delivery can be retried.");
        }
        AuditEvent event = audit.begin(
                actorResolver.resolve(),
                "RETRY_NOTIFICATION_DELIVERY",
                AUDIT_TARGET,
                channel.getName(),
                null,
                null,
                Map.of("delivery", seq),
                false);
        delivery.requeue(Instant.now());
        deliveries.save(delivery);
        audit.succeed(event, 1);
        return deliveryView(delivery);
    }

    private ChannelTestResultView send(String name, String kind, String config, String secret) {
        AuditEvent event = audit.begin(
                actorResolver.resolve(),
                "TEST_NOTIFICATION_CHANNEL",
                AUDIT_TARGET,
                name,
                null,
                null,
                Map.of("kind", kind),
                false);
        NotificationSender sender = senders.stream()
                .filter(s -> s.kind().equals(kind))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No sender for channel kind " + kind));
        // The server is about to fetch this channel's destination, so a channel stored before the rule existed is
        // checked here too (ADR-0227): the test button must not become a request to an address of the caller's
        // choosing.
        try {
            validator.requireDestination(kind, config, secret);
        } catch (IllegalArgumentException e) {
            audit.fail(event, e.getMessage());
            return new ChannelTestResultView(false, true, e.getMessage(), 0);
        }
        // A PagerDuty test opens an incident and resolves it at once, so no test leaves a page open.
        List<AlertPayloads.Item> items = "PAGERDUTY".equals(kind)
                ? List.of(
                        new AlertPayloads.Item("test", TransitionKind.FIRED, null),
                        new AlertPayloads.Item("test", TransitionKind.RESOLVED, null))
                : List.of(new AlertPayloads.Item("test", TransitionKind.FIRED, null));
        String payload =
                payloads.build(UUID.randomUUID(), "Test notification from Rahdar", "INFO", null, items, Instant.now());

        long started = System.nanoTime();
        NotificationSender.Result result = sender.send(0L, config, secret, payload);
        long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        if (result.success()) {
            audit.succeed(event, 1);
        } else {
            audit.fail(event, result.error());
        }
        return new ChannelTestResultView(result.success(), result.permanent(), result.error(), millis);
    }

    private NotificationChannelView view(NotificationChannelEntity channel) {
        return mapper.channel(channel, ruleChannels.countByChannelId(channel.getId()), null);
    }

    private static ChannelHealthView health(
            AlertDeliveryEntity latest, AlertDeliveryRepository.ChannelDeliveryCounts counts) {
        if (latest == null) {
            return null;
        }
        return new ChannelHealthView(
                latest.getState(),
                latest.getCreatedAt(),
                latest.getDeliveredAt(),
                latest.getLastError(),
                counts == null ? 0 : counts.getPending(),
                counts == null ? 0 : counts.getFailed(),
                counts == null ? 0 : counts.getSent());
    }

    private AlertDeliveryView deliveryView(AlertDeliveryEntity d) {
        String summary;
        try {
            NoticePayload notice = NoticePayload.parseOrNull(d.getPayload(), json);
            summary = notice != null
                    ? NoticeFormatter.headline(notice)
                    : AlertMessageFormatter.title(AlertMessage.parse(d.getPayload(), json));
        } catch (RuntimeException _) {
            summary = "(unreadable payload)";
        }
        return new AlertDeliveryView(
                d.getSeq(),
                d.getRuleId(),
                d.getKind(),
                d.getSource(),
                summary,
                d.getState(),
                d.getAttempts(),
                d.getLastError(),
                d.getCreatedAt(),
                d.getNextAttemptAt(),
                d.getDeliveredAt());
    }

    private String storedSecret(NotificationChannelEntity channel) {
        return channel.getSealed() == null
                ? ""
                : vault.open(channel.getId() + "|" + channel.getKind(), channel.getSealed());
    }

    private void seal(NotificationChannelEntity channel, String plaintext) {
        channel.replaceSecret(vault.seal(channel.getId() + "|" + channel.getKind(), plaintext));
        channels.save(channel);
    }

    private NotificationChannelEntity requireChannel(UUID channelId) {
        return channels.findById(channelId).orElseThrow(() -> new NotFoundException("NotificationChannel", channelId));
    }
}
