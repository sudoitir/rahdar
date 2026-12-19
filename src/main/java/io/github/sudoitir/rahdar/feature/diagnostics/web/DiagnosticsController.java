package io.github.sudoitir.rahdar.feature.diagnostics.web;

import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorLimiter;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorLimiter.Refusal;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorLog;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorReport;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorReports;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorReports.InvalidReportException;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleStacks;
import io.github.sudoitir.rahdar.feature.diagnostics.DiagnosticsProblems;
import io.github.sudoitir.rahdar.feature.diagnostics.DiagnosticsService;
import io.github.sudoitir.rahdar.feature.diagnostics.DiagnosticsService.Section;
import io.github.sudoitir.rahdar.feature.diagnostics.DiagnosticsService.Snapshot;
import io.github.sudoitir.rahdar.feature.diagnostics.web.DiagnosticsViews.BundleView;
import io.github.sudoitir.rahdar.feature.diagnostics.web.DiagnosticsViews.DownloadRequest;
import io.github.sudoitir.rahdar.feature.diagnostics.web.DiagnosticsViews.SummaryView;
import io.github.sudoitir.rahdar.kernel.core.Branding;
import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The bug-report summary for any signed-in user, and the support bundle for an administrator (diagnostics spec):
 * prepare a snapshot to preview, then download the kept sections of it as a zip.
 */
@RestController
@RequiredArgsConstructor
public class DiagnosticsController {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private static final String FILE_PREFIX =
            Branding.PRODUCT_NAME.toLowerCase(Locale.ROOT).replace(' ', '-');

    private final DiagnosticsService diagnostics;
    private final ConsoleErrorLimiter limiter;
    private final ConsoleErrorLog consoleLog;
    private final ConsoleStacks stacks;
    private final JsonMapper json;

    @GetMapping("/diagnostics/summary")
    public SummaryView summary() {
        return SummaryView.of(diagnostics.summary());
    }

    /**
     * One console error report from a signed-in user's browser, written as one log line (ADR-0271). The rate limit
     * counts every request, then the size is bounded while reading, so a flood of bad bodies is bounded too.
     */
    @PostMapping(value = "/diagnostics/console-errors", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> consoleError(
            HttpServletRequest request, @AuthenticationPrincipal RahdarPrincipal principal) throws IOException {
        String user = principal == null ? "unknown" : String.valueOf(principal.userId());
        HttpSession session = request.getSession(false);
        Optional<Refusal> refusal = limiter.admit(session != null ? "s:" + session.getId() : "u:" + user);
        if (refusal.isPresent()) {
            ProblemDetail problem = Problems.of(
                    DiagnosticsProblems.CONSOLE_ERROR_RATE_LIMITED,
                    "Over the limit of console error reports for "
                            + refusal.get().scope() + " in this minute.");
            return ResponseEntity.status(problem.getStatus())
                    .header(
                            HttpHeaders.RETRY_AFTER,
                            String.valueOf(refusal.get().retryAfterSeconds()))
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problem);
        }
        byte[] body = request.getContentLengthLong() > ConsoleErrorReports.MAX_BODY_BYTES
                ? null
                : request.getInputStream().readNBytes(ConsoleErrorReports.MAX_BODY_BYTES + 1);
        if (body == null || body.length > ConsoleErrorReports.MAX_BODY_BYTES) {
            return problem(Problems.of(
                    DiagnosticsProblems.CONSOLE_ERROR_TOO_LARGE,
                    "A console error report may be at most " + ConsoleErrorReports.MAX_BODY_BYTES + " bytes."));
        }
        ConsoleErrorReport report;
        try {
            JsonNode tree = json.readTree(body);
            report = ConsoleErrorReports.parse(tree);
        } catch (InvalidReportException e) {
            ProblemDetail problem = Problems.of(CoreProblems.VALIDATION, "One or more fields are invalid.");
            problem.setProperty("errors", List.of(Map.of("field", e.field(), "message", e.getMessage())));
            return problem(problem);
        } catch (JacksonException e) {
            ProblemDetail problem = Problems.of(CoreProblems.VALIDATION, "The body is not valid JSON.");
            problem.setProperty("errors", List.of(Map.of("field", "body", "message", "The body is not valid JSON.")));
            return problem(problem);
        }
        List<String> stack = stacks.lines(report.frames(), request.getHeader(HttpHeaders.ORIGIN));
        consoleLog.write(
                report,
                stack,
                user,
                ConsoleErrorReports.sanitise(request.getHeader(HttpHeaders.USER_AGENT), 256, false));
        return ResponseEntity.accepted().build();
    }

    private static ResponseEntity<Object> problem(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @PostMapping("/admin/diagnostics/bundles")
    @ResponseStatus(HttpStatus.CREATED)
    public BundleView prepare() {
        return BundleView.of(diagnostics.prepare());
    }

    @PostMapping(value = "/admin/diagnostics/bundles/{id}/download", produces = "application/zip")
    public ResponseEntity<StreamingResponseBody> download(
            @PathVariable UUID id, @Valid @RequestBody DownloadRequest request) {
        Snapshot bundle = diagnostics.take(id, request.sections());
        String fileName = "%s-diagnostics-%s.zip".formatted(FILE_PREFIX, STAMP.format(bundle.createdAt()));
        StreamingResponseBody body = out -> {
            try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                for (Section section : bundle.sections()) {
                    ZipEntry entry = new ZipEntry(section.fileName());
                    entry.setTime(bundle.createdAt().toEpochMilli());
                    zip.putNextEntry(entry);
                    zip.write(section.content().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
        };
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName)
                                .build()
                                .toString())
                .body(body);
    }
}
