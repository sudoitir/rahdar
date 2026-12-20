package io.github.sudoitir.rahdar.feature.diagnostics;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorReport.Frame;
import io.github.sudoitir.rahdar.feature.diagnostics.SourceMapV3.Position;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Maps the frames of a reported stack to the console's own source, using the source maps built with the image. A
 * frame is mapped only when it names one of this build's {@code /assets/*.js} files; anything else is left as
 * received, and a guess is never made (ADR-0271).
 */
@Component
public class ConsoleStacks {

    private static final Logger LOG = LoggerFactory.getLogger(ConsoleStacks.class);
    private static final String MAPS = "console-sourcemaps/assets/";
    private static final Pattern URL = Pattern.compile("^(https?://[^/?#]+)(/[^?#]*)?");
    private static final Pattern ASSET = Pattern.compile("^/assets/([A-Za-z0-9._-]+\\.js)$");
    private static final long MAX_WEIGHT_BYTES = 64L * 1024 * 1024;

    /** A decoded map and the size of its file; {@code map} is null when the file could not be read. */
    private record Loaded(SourceMapV3 map, int bytes) {}

    private final JsonMapper json;
    private final Cache<String, Loaded> cache = Caffeine.newBuilder()
            .maximumWeight(MAX_WEIGHT_BYTES)
            .weigher((String name, Loaded loaded) -> Math.max(1, loaded.bytes()))
            .expireAfterAccess(Duration.ofMinutes(30))
            .build();

    public ConsoleStacks(JsonMapper json) {
        this.json = json;
    }

    /**
     * The lines of a stack, each four spaces, {@code at } and the frame.
     *
     * @param origin the request's {@code Origin} header, or null
     */
    public List<String> lines(List<Frame> frames, String origin) {
        List<String> out = new ArrayList<>(frames.size());
        for (Frame frame : frames) {
            out.add("    at " + render(frame, origin));
        }
        return out;
    }

    private String render(Frame frame, String origin) {
        if (!frame.parsed()) {
            return frame.text();
        }
        Matcher url = URL.matcher(frame.url());
        if (!url.find() || (origin != null && !origin.equals(url.group(1)))) {
            return frame.text();
        }
        Matcher asset = ASSET.matcher(url.group(2) == null ? "" : url.group(2));
        if (!asset.matches() || asset.group(1).contains("..")) {
            return frame.text();
        }
        Loaded loaded = cache.get(asset.group(1), this::load);
        if (loaded == null) {
            return frame.text() + " [not mapped: another build]";
        }
        if (loaded.map() == null) {
            return frame.text() + " [not mapped: unreadable map]";
        }
        Optional<Position> position = loaded.map().lookup(frame.line(), frame.column());
        if (position.isEmpty()) {
            return frame.text() + " [not mapped: no mapping at this position]";
        }
        Position p = position.get();
        String name = p.name() != null ? p.name() : frame.function().isBlank() ? "<anonymous>" : frame.function();
        return name + " (" + cleanSource(p.source()) + ":" + p.line() + ":" + p.column() + ")";
    }

    /** Null when this build has no such map, which Caffeine does not cache. */
    private Loaded load(String name) {
        try (InputStream in = ConsoleStacks.class.getClassLoader().getResourceAsStream(MAPS + name + ".map")) {
            if (in == null) {
                return null;
            }
            byte[] bytes = in.readAllBytes();
            try {
                return new Loaded(SourceMapV3.parse(json.readTree(bytes)), bytes.length);
            } catch (RuntimeException e) {
                LOG.debug("Source map {} is unreadable", name, e);
                return new Loaded(null, bytes.length);
            }
        } catch (IOException e) {
            LOG.debug("Source map {} could not be read", name, e);
            return new Loaded(null, 1);
        }
    }

    private static String cleanSource(String source) {
        String s = source;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String prefix : List.of("webpack://", "../", "./", "/")) {
                if (s.startsWith(prefix)) {
                    s = s.substring(prefix.length());
                    changed = true;
                }
            }
        }
        return s;
    }
}
