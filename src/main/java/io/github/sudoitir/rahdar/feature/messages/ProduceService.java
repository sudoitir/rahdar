package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceHeader;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProducePartitionView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProducePreviewView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceSide;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceSideView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages.RecordHeader;
import io.github.sudoitir.rahdar.platform.broker.InvalidRecordException;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.Produced;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Encoded;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Encoding;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Side;
import io.github.sudoitir.rahdar.platform.broker.SchemaBindingLookup;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Produces one record to a topic (ADR-0240): previewed, pinned to what was previewed, gated and audited without its
 * content. The preview writes nothing and says where the record will go and what will be written; produce sends the
 * preview's etag back, so a record whose schema, bindings or partition count moved since is refused as stale. The
 * etag covers the encoded bytes and not the end offsets, which always move. A schema is never registered.
 */
@Service
public class ProduceService {

    /** What the gate holds of a produce, in the request's own words. Its content is sealed in the held row. */
    public record ProduceParams(
            UUID clusterId,
            String topic,
            Integer partition,
            ProduceSide key,
            ProduceSide value,
            List<ProduceHeader> headers,
            String etag) {}

    /** What a produce did. */
    public sealed interface Outcome {

        /** The record was written; {@code produced} says where when the broker did. */
        record Written(Produced produced) implements Outcome {}

        /** The confirmation never came back: the record may or may not be on the topic (ADR-0211). */
        record InDoubt(String detail) implements Outcome {}
    }

    private static final String AUDIT_ACTION = "PRODUCE_RECORD";
    private static final String OPENBROKER_PREFIX = "openbroker.";
    static final int MAX_HEADERS = 64;

    private final ClusterAccessGuard access;
    private final SystemExtensions extensions;
    private final RecordEncoder encoder;
    private final SchemaBindingLookup bindings;
    private final BrokerMessages messages;
    private final AuditService audit;
    private final ActorResolver actors;
    private final OperationGate gate;

    /**
     * The encoder and the bindings belong to a system module (Kafka's), so a context without one, as a module's
     * slice is, still starts, and a produce there is refused as unavailable instead of failing to wire.
     */
    @Autowired
    public ProduceService(
            ClusterAccessGuard access,
            SystemExtensions extensions,
            ObjectProvider<RecordEncoder> encoders,
            ObjectProvider<SchemaBindingLookup> bindings,
            BrokerMessages messages,
            AuditService audit,
            ActorResolver actors,
            OperationGate gate) {
        this(
                access,
                extensions,
                encoders.getIfAvailable(RecordEncoder::unavailable),
                bindings.getIfAvailable(SchemaBindingLookup::none),
                messages,
                audit,
                actors,
                gate);
    }

    ProduceService(
            ClusterAccessGuard access,
            SystemExtensions extensions,
            RecordEncoder encoder,
            SchemaBindingLookup bindings,
            BrokerMessages messages,
            AuditService audit,
            ActorResolver actors,
            OperationGate gate) {
        this.access = access;
        this.extensions = extensions;
        this.encoder = encoder;
        this.bindings = bindings;
        this.messages = messages;
        this.audit = audit;
        this.actors = actors;
        this.gate = gate;
    }

    /** Everything a produce would write, encoded, with the state it was computed from. */
    private record Prepared(
            ResourceId topic,
            int partitions,
            String rule,
            Integer partition,
            Encoded key,
            Encoded value,
            List<RecordHeader> headers,
            String etag) {}

    /** The encoding a side defaults to: its registry serde when it has a binding, otherwise text. */
    public String defaultEncoding(UUID clusterId, ResourceId topic, Side side) {
        return encoder.bound(clusterId, topic.name(), side) ? Encoding.REGISTRY.name() : Encoding.TEXT.name();
    }

    /** What the record would be and where it would go, with nothing written. */
    public ProducePreviewView preview(UUID clusterId, ResourceId topic, ProduceRequest request) {
        Prepared prepared =
                prepare(clusterId, topic, request.partition(), request.key(), request.value(), request.headers());
        List<String> warnings = new ArrayList<>();
        if (!prepared.key().validated() || !prepared.value().validated()) {
            warnings.add("The schema could not be validated for this record, so it is written as typed.");
        }
        return new ProducePreviewView(
                topic.name(),
                prepared.partitions(),
                new ProducePartitionView(prepared.rule(), prepared.partition()),
                side(prepared.key()),
                side(prepared.value()),
                prepared.headers().size(),
                prepared.etag(),
                warnings);
    }

    /** Produces the record, passing the approval gate as {@code message.produce}. */
    public Outcome produce(UUID clusterId, ResourceId topic, ProduceRequest request) {
        // Who may produce is settled before anything about the request is: an unauthorised caller is refused as such.
        access.requireResource(clusterId, ResourceRef.destination(topic.name()), MessagePermissions.MESSAGE_PRODUCE);
        if (request.etag() == null || request.etag().isBlank()) {
            throw new IllegalArgumentException("Preview first, then send the preview's etag.");
        }
        // A record that no longer fits, or whose state moved, is refused now, before it is held for anyone to approve.
        ProduceParams params = new ProduceParams(
                clusterId,
                topic.format(),
                request.partition(),
                request.key(),
                request.value(),
                request.headers(),
                request.etag());
        if (!request.etag().equals(etagOf(params))) {
            AuditEvent event = audit.begin(
                    actors.resolve(),
                    AUDIT_ACTION,
                    "DESTINATION",
                    topic.name(),
                    clusterId,
                    null,
                    requestedParams(topic, params),
                    false);
            String message = "The topic or its schemas changed since the preview. Preview again.";
            audit.fail(event, message);
            throw new StalePreviewException(message);
        }
        return gated(params);
    }

    @Gated("message.produce")
    private Outcome gated(ProduceParams p) {
        return gate.run(Operation.of(p), () -> run(p));
    }

    /**
     * The state key of a produce for the gate's estimate: an approved request whose key moved is refused as changed
     * since it was requested. A record that no longer encodes (the partition is gone, a binding moved, the registry
     * rejects it) has a key no preview's etag can equal, built from what failed and never from content, so it is
     * refused the same way and the requester is told to preview again.
     */
    public String etagOf(ProduceParams p) {
        try {
            return prepare(p.clusterId(), ResourceId.parse(p.topic()), p.partition(), p.key(), p.value(), p.headers())
                    .etag();
        } catch (InvalidRecordException e) {
            return unencodable(e.field());
        } catch (NotFoundException _) {
            return unencodable("schema");
        }
    }

    static final String UNENCODABLE = "unencodable:";

    private static String unencodable(String what) {
        return UNENCODABLE + HexFormat.of().formatHex(sha256().digest(what.getBytes(StandardCharsets.UTF_8)), 0, 8);
    }

    /**
     * Runs an approved produce as it was requested. Every attempt is audited, including one whose record can no
     * longer be encoded because the world moved since the preview (the partition is gone, a binding changed, the
     * registry rejects the record): that is a stale preview, refused as such and recorded as failed.
     */
    public Outcome run(ProduceParams p) {
        ResourceId topic = ResourceId.parse(p.topic());
        Prepared prepared = null;
        RuntimeException unfit = null;
        try {
            prepared = prepare(p.clusterId(), topic, p.partition(), p.key(), p.value(), p.headers());
        } catch (InvalidRecordException | NotFoundException e) {
            unfit = e;
        }
        AuditEvent event = audit.begin(
                actors.resolve(),
                AUDIT_ACTION,
                "DESTINATION",
                topic.name(),
                p.clusterId(),
                null,
                prepared == null ? requestedParams(topic, p) : auditParams(topic, prepared, p),
                false);
        try {
            if (unfit != null) {
                // What failed, never why in the registry's words: a serde's message can carry a value.
                throw new StalePreviewException(
                        unfit instanceof InvalidRecordException invalid
                                ? "The " + invalid.field() + " no longer fits what was previewed. Preview again."
                                : "A schema the record needs is gone. Preview again.");
            }
            if (!prepared.etag().equals(p.etag())) {
                throw new StalePreviewException("The topic or its schemas changed since the preview. Preview again.");
            }
            Object before = endOffsets(p.clusterId(), topic, prepared);
            Produced produced = messages.produce(
                    p.clusterId(),
                    topic,
                    prepared.partition(),
                    prepared.key().bytes(),
                    prepared.value().bytes(),
                    prepared.headers());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("before", before);
            detail.put(
                    "after",
                    produced.offset() == null
                            ? "not reported"
                            : Map.of(
                                    "partition",
                                    produced.partition() == null ? -1 : produced.partition(),
                                    "offset",
                                    produced.offset()));
            audit.finish(event, false, 1, null, detail);
            return new Outcome.Written(produced);
        } catch (SendInDoubtException e) {
            audit.inDoubt(event, e.getMessage());
            return new Outcome.InDoubt(e.getMessage());
        } catch (RuntimeException e) {
            audit.fail(event, failure(e));
            throw e;
        }
    }

    /**
     * What the audit records of a failed attempt: the text of the refusals that are written for people, and for
     * anything else only its kind, because a broker or serde message can carry the record's content.
     */
    private static String failure(RuntimeException e) {
        return e instanceof StalePreviewException || e instanceof InvalidRecordException
                ? e.getMessage()
                : "The produce failed: " + e.getClass().getSimpleName();
    }

    // ---- preparing ----------------------------------------------------------------------------------------

    private Prepared prepare(
            UUID clusterId,
            ResourceId topic,
            Integer partition,
            ProduceSide key,
            ProduceSide value,
            List<ProduceHeader> headers) {
        access.requireResource(clusterId, ResourceRef.destination(topic.name()), MessagePermissions.MESSAGE_PRODUCE);
        SortedMap<Integer, LogBounds.Bounds> partitions =
                extensions.require(clusterId, LogBounds.class).partitions(clusterId, topic);
        if (partition != null && !partitions.containsKey(partition)) {
            throw new InvalidRecordException(
                    "partition",
                    "The topic has " + partitions.size() + " partitions; partition " + partition + " is not one.");
        }
        List<RecordHeader> recordHeaders = headers(headers == null ? List.of() : headers);
        Encoded encodedKey = encoder.encode(clusterId, topic.name(), Side.KEY, input(key));
        Encoded encodedValue = encoder.encode(clusterId, topic.name(), Side.VALUE, input(value));
        String rule = partition != null ? "EXPLICIT" : encodedKey.bytes() != null ? "KEY_HASH" : "PRODUCER_CHOOSES";
        String etag = etag(clusterId, topic, partitions.size(), partition, encodedKey, encodedValue, recordHeaders);
        return new Prepared(topic, partitions.size(), rule, partition, encodedKey, encodedValue, recordHeaders, etag);
    }

    private static RecordEncoder.Input input(ProduceSide side) {
        if (side == null) {
            return new RecordEncoder.Input(Encoding.NONE, null, null, null);
        }
        try {
            return new RecordEncoder.Input(
                    side.encoding() == null ? Encoding.NONE : Encoding.valueOf(side.encoding()),
                    side.content(),
                    side.version(),
                    side.messageName());
        } catch (IllegalArgumentException _) {
            throw new InvalidRecordException("encoding", "An encoding is NONE, TEXT, JSON, BASE64 or REGISTRY.");
        }
    }

    private static List<RecordHeader> headers(List<ProduceHeader> headers) {
        if (headers.size() > MAX_HEADERS) {
            throw new InvalidRecordException("headers", "A record carries at most " + MAX_HEADERS + " headers here.");
        }
        List<RecordHeader> out = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            ProduceHeader h = headers.get(i);
            String field = "headers[" + i + "]";
            if (h.name() == null || h.name().isBlank()) {
                throw new InvalidRecordException(field + ".name", "A header needs a name.");
            }
            if (h.name().startsWith(OPENBROKER_PREFIX)) {
                throw new InvalidRecordException(
                        field + ".name", "Names starting with " + OPENBROKER_PREFIX + " belong to the driver.");
            }
            boolean text = !"BASE64".equals(h.encoding());
            byte[] bytes;
            try {
                bytes = text
                        ? (h.value() == null ? "" : h.value()).getBytes(StandardCharsets.UTF_8)
                        : Base64.getDecoder()
                                .decode(h.value() == null ? "" : h.value().strip());
            } catch (IllegalArgumentException _) {
                throw new InvalidRecordException(field + ".value", "The header value is not valid base64.");
            }
            out.add(new RecordHeader(h.name(), bytes, text));
        }
        return out;
    }

    private static ProduceSideView side(Encoded e) {
        return new ProduceSideView(
                e.size(), e.encoding().name(), e.subject(), e.version(), e.schemaId(), e.messageName(), e.validated());
    }

    // ---- the etag and the audit ---------------------------------------------------------------------------

    private String etag(
            UUID clusterId,
            ResourceId topic,
            int partitions,
            Integer partition,
            Encoded key,
            Encoded value,
            List<RecordHeader> headers) {
        MessageDigest digest = sha256();
        update(digest, topic.format());
        update(digest, Integer.toString(partitions));
        update(digest, partition == null ? "" : partition.toString());
        for (Side side : Side.values()) {
            String serde = bindings.serde(clusterId, topic.name(), side.field());
            update(digest, serde == null ? "" : serde);
        }
        for (Encoded e : List.of(key, value)) {
            update(digest, e.encoding().name());
            update(digest, e.subject() == null ? "" : e.subject());
            update(digest, e.version() == null ? "" : e.version().toString());
            digest.update(e.bytes() == null ? new byte[] {0} : e.bytes());
            digest.update((byte) 0);
        }
        for (RecordHeader h : headers) {
            update(digest, h.name());
            update(digest, h.text() ? "TEXT" : "BASE64");
            digest.update(h.value());
            digest.update((byte) 0);
        }
        return HexFormat.of().formatHex(digest.digest(), 0, 16);
    }

    private static void update(MessageDigest digest, String part) {
        digest.update(part.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hash(byte[] bytes) {
        return bytes == null ? null : HexFormat.of().formatHex(sha256().digest(bytes));
    }

    /** What a produce asked for, when it could not be encoded: the target, the encodings and the header names. */
    private static Map<String, Object> requestedParams(ResourceId topic, ProduceParams p) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("topic", topic.format());
        out.put("partition", p.partition());
        out.put("keyEncoding", p.key() == null ? "NONE" : p.key().encoding());
        out.put("valueEncoding", p.value() == null ? "NONE" : p.value().encoding());
        out.put(
                "headerNames",
                p.headers() == null
                        ? List.of()
                        : p.headers().stream().map(ProduceHeader::name).toList());
        return out;
    }

    /** Sizes, hashes, names and the schema's identity, never the content (ADR-0240). */
    private static Map<String, Object> auditParams(ResourceId topic, Prepared p, ProduceParams params) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("topic", topic.format());
        out.put("partitionRule", p.rule());
        if (p.partition() != null) {
            out.put("partition", p.partition());
        }
        out.put("key", sideAudit(p.key()));
        out.put("value", sideAudit(p.value()));
        List<Map<String, Object>> headers = new ArrayList<>();
        for (RecordHeader h : p.headers()) {
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("name", h.name());
            header.put("bytes", h.value().length);
            header.put("sha256", hash(h.value()));
            headers.add(header);
        }
        out.put("headers", headers);
        return out;
    }

    private static Map<String, Object> sideAudit(Encoded e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("encoding", e.encoding().name());
        out.put("bytes", e.size());
        if (e.bytes() != null) {
            out.put("sha256", hash(e.bytes()));
        }
        if (e.subject() != null) {
            out.put("subject", e.subject());
            out.put("version", e.version());
        }
        return out;
    }

    /** The end offset of the target partition, or of every partition when the producer picks. */
    private Object endOffsets(UUID clusterId, ResourceId topic, Prepared p) {
        SortedMap<Integer, LogBounds.Bounds> partitions =
                extensions.require(clusterId, LogBounds.class).partitions(clusterId, topic);
        Map<Integer, Long> ends = new TreeMap<>();
        partitions.forEach((n, b) -> {
            if (p.partition() == null || p.partition().equals(n)) {
                ends.put(n, b.end());
            }
        });
        return ends;
    }
}
