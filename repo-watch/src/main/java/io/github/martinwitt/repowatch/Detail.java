package io.github.martinwitt.repowatch;

import java.util.List;

/**
 * The conversation of one item. All {@code bodyHtml} values are rendered and sanitized by GitHub.
 */
public record Detail(
        String bodyHtml,
        int additions,
        int deletions,
        int changedFiles,
        List<Check> checks,
        List<Comment> comments) {

    public record Check(String name, String state, String url) {}

    /**
     * @param kind empty for a plain comment, otherwise the review verdict
     */
    public record Comment(String author, String kind, String bodyHtml, String createdAt) {}
}
