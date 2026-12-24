package io.github.sudoitir.rahdar.feature.auditexport;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED;

import io.github.sudoitir.rahdar.feature.auditexport.wire.SyslogSender;
import io.github.sudoitir.rahdar.feature.auditexport.wire.TlsTrust;
import io.github.sudoitir.rahdar.kernel.core.Branding;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Where a destination is and how it is spoken to. Nothing here is secret once {@link #withoutPath} was called: the path of an
 * address often is the credential, and is kept with the secrets.
 */
public record AuditDestinationSettings(
        @Schema(requiredMode = NOT_REQUIRED, description = "Syslog: the host.")
        String host,

        @Schema(requiredMode = NOT_REQUIRED, description = "Syslog: the TLS port.")
        Integer port,

        @Schema(requiredMode = NOT_REQUIRED, description = "Syslog: the facility, 0 to 23; 13 when it is left out.")
        Integer facility,

        @Schema(
                requiredMode = NOT_REQUIRED,
                description = "Syslog: the id of the structured data; audit@32473 when it is left out.")
        String structuredDataId,

        @Schema(requiredMode = NOT_REQUIRED, description = "Syslog: what this installation calls itself.")
        String hostname,

        @Schema(
                requiredMode = NOT_REQUIRED,
                description = "Webhook: the https address. Splunk and Elasticsearch: the https address of the server,"
                        + " without the path of the API. A path or query is kept as a secret: it is never returned, and hasPath"
                        + " says that there is one. On a change, an address without a path keeps the stored one, and one"
                        + " that ends with / after the host and port removes it. Another host or port needs it again."
                        + " Whoever enters a path, the stored one too, or removes it enters the other secrets again.")
        String url,

        @Schema(requiredMode = NOT_REQUIRED, description = "Elasticsearch: the index or data stream.")
        String index,

        @Schema(
                requiredMode = NOT_REQUIRED,
                description = "Elasticsearch: the user, when it signs in with a password and not with an API key.")
        String username,

        @Schema(
                requiredMode = NOT_REQUIRED,
                description =
                        "Splunk: the source type of the events. A new destination gets rahdar:audit when it is left"
                                + " out, and one that is changed keeps the one it has.")
        String sourceType,

        @Schema(
                requiredMode = NOT_REQUIRED,
                description =
                        "Certificate authorities to trust besides the well-known ones, as PEM. Only certificates are"
                                + " kept, and a private key is refused.")
        String caPem) {

    /** It is stored with each destination, so searches there go on working when it changes here. */
    static final String DEFAULT_SOURCE_TYPE = Branding.PRODUCT_NAME.toLowerCase(Locale.ROOT) + ":audit";

    private static final int HTTPS = 443;
    private static final int MAX_TEXT = 255;
    private static final int MAX_URL = 2048;
    /** An operation carries it twice, before and after, in 64 KiB. */
    private static final int MAX_CA = 16 * 1024;

    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9._:-]+");
    private static final Pattern STRUCTURED_DATA_ID = Pattern.compile("[\\x21-\\x7E&&[^=\\]\"]]{1,32}");

    private static final Pattern SOURCE_TYPE = Pattern.compile("[A-Za-z0-9_:.-]{1,100}");

    private static final Map<AuditDestinationKind, Set<String>> FIELDS = Map.of(
            AuditDestinationKind.SYSLOG, Set.of("host", "port", "facility", "structuredDataId", "hostname", "caPem"),
            AuditDestinationKind.WEBHOOK, Set.of("url", "caPem"),
            AuditDestinationKind.SPLUNK_HEC, Set.of("url", "sourceType", "caPem"),
            AuditDestinationKind.ELASTIC, Set.of("url", "index", "username", "caPem"));

    /** In the form a held request keeps text in, without what is blank. */
    AuditDestinationSettings tidied() {
        return new AuditDestinationSettings(
                tidied(host),
                port,
                facility,
                tidied(structuredDataId),
                tidied(hostname),
                tidied(url),
                tidied(index),
                tidied(username),
                tidied(sourceType),
                tidied(caPem));
    }

    static String tidied(String text) {
        return text == null || text.isBlank() ? null : Normalizer.normalize(text.strip(), Normalizer.Form.NFC);
    }

    /** @throws IllegalArgumentException naming the field, never its value */
    void requireValid(AuditDestinationKind kind) {
        present()
                .forEach((field, _) -> require(
                        FIELDS.get(kind).contains(field),
                        field,
                        "does not apply to a destination of the kind " + kind));
        require(caPem == null || caPem.length() <= MAX_CA, "caPem", "is longer than 16 KiB");
        TlsTrust.fingerprints(caPem);
        if (kind == AuditDestinationKind.SYSLOG) {
            requireSyslog();
            return;
        }
        requireUrl(kind);
        require(
                sourceType == null || SOURCE_TYPE.matcher(sourceType).matches(),
                "sourceType",
                "has 1 to 100 letters, digits and _ : . -");
        if (kind == AuditDestinationKind.ELASTIC) {
            require(index != null && index.length() <= MAX_TEXT, "index", "is needed, with up to 255 characters");
            require(
                    username == null || username.length() <= MAX_TEXT && username.indexOf(':') < 0,
                    "username",
                    "has up to 255 characters and no colon");
        }
    }

    private void requireSyslog() {
        require(
                host != null && host.length() <= MAX_TEXT && HOST.matcher(host).matches(),
                "host",
                "is needed: a host name or an IP address");
        require(port != null && port >= 1 && port <= 65535, "port", "is needed, from 1 to 65535");
        require(facility == null || facility >= 0 && facility <= 23, "facility", "is a number from 0 to 23");
        require(
                structuredDataId == null
                        || STRUCTURED_DATA_ID.matcher(structuredDataId).matches(),
                "structuredDataId",
                "has 1 to 32 printable characters without a space, =, ] and quotes");
        require(hostname == null || hostname.length() <= MAX_TEXT, "hostname", "has up to 255 characters");
    }

    private void requireUrl(AuditDestinationKind kind) {
        URI uri = null;
        if (url != null
                && url.length() <= MAX_URL
                && StandardCharsets.US_ASCII.newEncoder().canEncode(url)) {
            try {
                uri = URI.create(url);
            } catch (IllegalArgumentException _) {
                // Its message has the whole address in it.
            }
        }
        require(
                uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null,
                "url",
                "is needed: an https address with a host");
        require(uri.getUserInfo() == null, "url", "must not have credentials in it");
        require(uri.getHost().indexOf('%') < 0, "url", "must not name a network interface");
        require(
                uri.getPort() == -1 || uri.getPort() >= 1 && uri.getPort() <= 65535,
                "url",
                "has a port that is not one");
        require(uri.getFragment() == null, "url", "must not have a fragment");
        require(
                kind == AuditDestinationKind.WEBHOOK || uri.getQuery() == null,
                "url",
                "is the address of the server and must not have a query");
    }

    private static void require(boolean valid, String field, String problem) {
        if (!valid) {
            throw new IllegalArgumentException("settings." + field + ": " + problem);
        }
    }

    private Map<String, Object> present() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("host", host);
        fields.put("port", port);
        fields.put("facility", facility);
        fields.put("structuredDataId", structuredDataId);
        fields.put("hostname", hostname);
        fields.put("url", url);
        fields.put("index", index);
        fields.put("username", username);
        fields.put("sourceType", sourceType);
        fields.put("caPem", caPem);
        fields.values().removeIf(Objects::isNull);
        return fields;
    }

    private URI address() {
        return URI.create(url);
    }

    /** @param path what {@link #path} took out; null for none */
    URI address(String path) {
        return URI.create(path == null ? url : url + path);
    }

    /** The path with the query; {@code /} when the address says that there is none, null when it says nothing. */
    String path() {
        if (url == null) {
            return null;
        }
        String query = address().getRawQuery();
        String path = address().getRawPath() + (query == null ? "" : "?" + query);
        return path.isEmpty() ? null : path;
    }

    AuditDestinationSettings withoutPath() {
        if (url == null) {
            return this;
        }
        int port = address().getPort();
        String origin = "https://" + address().getHost() + (port < 0 ? "" : ":" + port);
        return new AuditDestinationSettings(
                host, this.port, facility, structuredDataId, hostname, origin, index, username, sourceType, caPem);
    }

    /** Without anything else that was in the text of the certificates, such as a comment. */
    AuditDestinationSettings withCertificatesOnly() {
        return new AuditDestinationSettings(
                host,
                port,
                facility,
                structuredDataId,
                hostname,
                url,
                index,
                username,
                sourceType,
                TlsTrust.certificatesOnly(caPem));
    }

    /** With a source type when none was given: the one it has, or the one of a new destination. */
    AuditDestinationSettings withSourceType(AuditDestinationKind kind, AuditDestinationSettings before) {
        if (kind != AuditDestinationKind.SPLUNK_HEC || sourceType != null) {
            return this;
        }
        String kept = before == null ? null : before.sourceType();
        return new AuditDestinationSettings(
                host,
                port,
                facility,
                structuredDataId,
                hostname,
                url,
                index,
                username,
                kept == null ? DEFAULT_SOURCE_TYPE : kept,
                caPem);
    }

    /** The host as it is looked up. */
    String target() {
        return url == null ? host : address().getHost();
    }

    int targetPort() {
        if (url == null) {
            return port;
        }
        return address().getPort() < 0 ? HTTPS : address().getPort();
    }

    /** All that approvers, records and logs see of the address. */
    String shownAddress() {
        return target() + ":" + targetPort();
    }

    List<String> certificates() {
        return TlsTrust.fingerprints(caPem);
    }

    /** Whether what is sent there now would be read by somebody else than before. Then the stored secrets do not go along. */
    boolean isElsewhere(AuditDestinationSettings before) {
        return !target().toLowerCase(Locale.ROOT).equals(before.target().toLowerCase(Locale.ROOT))
                || targetPort() != before.targetPort()
                || !certificates().equals(before.certificates());
    }

    int facilityOrDefault() {
        return facility == null ? SyslogSender.DEFAULT_FACILITY : facility;
    }

    String structuredDataIdOrDefault() {
        return structuredDataId == null ? SyslogSender.DEFAULT_STRUCTURED_DATA_ID : structuredDataId;
    }

    /** The path of an address can carry a token. */
    @Override
    public String toString() {
        return "AuditDestinationSettings[...]";
    }
}
