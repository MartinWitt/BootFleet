package io.github.martinwitt.repowatch;

import java.util.List;

/**
 * A pull request or issue as shown in the list.
 *
 * @param type {@code pr} or {@code issue}
 * @param status {@code open}, {@code draft}, {@code merged}, {@code closed} or {@code not-planned}
 * @param checks {@code success}, {@code failure}, {@code pending} or empty
 * @param review {@code approved}, {@code changes-requested}, {@code review-required} or empty
 */
public record Item(
        String repo,
        String type,
        int number,
        String title,
        String url,
        String author,
        boolean bot,
        String status,
        String checks,
        String review,
        List<Label> labels,
        int comments,
        String createdAt,
        String updatedAt) {

    public record Label(String name, String color) {}

    public boolean open() {
        return status.equals("open") || status.equals("draft");
    }
}
