package io.github.sudoitir.rahdar.kernel.core;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * One kind of failure the API reports, declared once: the stable {@code slug} that ends its RFC 9457 {@code type}
 * URI, the fixed {@code title}, the statuses it answers with and a description for the page that URI serves
 * (ADR-0260). Declare a type as a {@code public static final} constant in its module's {@code *Problems} class;
 * {@code ProblemCatalogueTest} writes every one to {@code docs/problems.json}, which the documentation site renders.
 */
public final class ProblemType {

    /** Lower-case kebab: letters and digits in words joined by single hyphens, starting with a letter. */
    private static final Pattern SLUG = Pattern.compile("[a-z][a-z0-9-]*");

    private final String slug;
    private final String title;
    private final String description;
    private final List<HttpStatus> statuses;

    private ProblemType(String slug, String title, String description, List<HttpStatus> statuses) {
        this.slug = slug;
        this.title = title;
        this.description = description;
        this.statuses = statuses;
    }

    /** Declares a type. Call it only from a static initialiser, so every type exists before the first request. */
    public static ProblemType define(
            String slug, String title, String description, HttpStatus status, HttpStatus... more) {
        if (slug == null || !SLUG.matcher(slug).matches() || slug.contains("--") || slug.endsWith("-")) {
            throw new IllegalArgumentException("A problem slug is lower-case kebab: " + slug);
        }
        if (title == null || title.isBlank() || description == null || description.isBlank()) {
            throw new IllegalArgumentException("Problem type " + slug + " needs a title and a description");
        }
        List<HttpStatus> statuses = new ArrayList<>();
        statuses.add(status);
        statuses.addAll(Arrays.asList(more));
        return new ProblemType(slug, title, description, List.copyOf(statuses));
    }

    /** A type that stands for every client error the framework reports, whichever 4xx it is. */
    public static ProblemType defineClientError(String slug, String title, String description) {
        return new ProblemType(slug, title, description, statusesWhere(HttpStatus::is4xxClientError));
    }

    /** A type that stands for every server error nothing else maps, whichever 5xx it is. */
    public static ProblemType defineServerError(String slug, String title, String description) {
        return new ProblemType(slug, title, description, statusesWhere(HttpStatus::is5xxServerError));
    }

    private static List<HttpStatus> statusesWhere(Predicate<HttpStatus> test) {
        return Arrays.stream(HttpStatus.values()).filter(test).toList();
    }

    public String slug() {
        return slug;
    }

    public String title() {
        return title;
    }

    public String description() {
        return description;
    }

    public List<HttpStatus> statuses() {
        return statuses;
    }

    public URI uri() {
        return URI.create(Problems.TYPE_BASE + slug);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ProblemType other && other.slug.equals(slug);
    }

    @Override
    public int hashCode() {
        return slug.hashCode();
    }

    @Override
    public String toString() {
        return slug;
    }
}
