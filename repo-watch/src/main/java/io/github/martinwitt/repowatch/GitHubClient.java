package io.github.martinwitt.repowatch;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** Reads from the GitHub GraphQL API. */
@Component
public class GitHubClient {

    private static final String COMMON =
            "number title url createdAt updatedAt state author { login __typename } "
                    + "labels(first: 10) { nodes { name color } } comments { totalCount } ";
    private static final String PR =
            COMMON
                    + "isDraft reviewDecision "
                    + "commits(last: 1) { nodes { commit { statusCheckRollup { state } } } }";
    private static final String ISSUE = COMMON + "stateReason";
    private static final String RECENT = "orderBy: {field: UPDATED_AT, direction: DESC}";

    // Ordered by last update, so a new comment on an old issue still makes it into the list.
    // ponytail: 100 open PRs/issues and 25 closed ones, no pagination. Add cursors if a watched
    // repo
    // outgrows that; the UI says when the list is cut off.
    private static final String LIST_QUERY =
            """
            query($owner: String!, $name: String!) {
              repository(owner: $owner, name: $name) {
                openPrs: pullRequests(first: 100, states: OPEN, %3$s) { totalCount nodes { %1$s } }
                closedPrs: pullRequests(first: 25, states: [CLOSED, MERGED], %3$s) { nodes { %1$s } }
                openIssues: issues(first: 100, states: OPEN, %3$s) { totalCount nodes { %2$s } }
                closedIssues: issues(first: 25, states: CLOSED, %3$s) { nodes { %2$s } }
              }
            }
            """
                    .formatted(PR, ISSUE, RECENT);

    private static final String DETAIL_QUERY =
            """
            query($owner: String!, $name: String!, $number: Int!) {
              repository(owner: $owner, name: $name) {
                issueOrPullRequest(number: $number) {
                  ... on Issue {
                    bodyHTML
                    comments(last: 50) { nodes { author { login } bodyHTML createdAt } }
                  }
                  ... on PullRequest {
                    bodyHTML additions deletions changedFiles
                    comments(last: 50) { nodes { author { login } bodyHTML createdAt } }
                    reviews(last: 30) { nodes { author { login } state bodyHTML createdAt } }
                    commits(last: 1) { nodes { commit { statusCheckRollup { contexts(first: 60) {
                      nodes {
                        ... on CheckRun { name conclusion status detailsUrl }
                        ... on StatusContext { context state targetUrl }
                      }
                    } } } } }
                  }
                }
              }
            }
            """;

    /** Open items beyond the first page are not loaded; {@code cutOff} says so. */
    public record Listing(List<Item> items, boolean cutOff) {}

    private final RestClient rest;
    private final boolean hasToken;

    public GitHubClient(
            @Value("${repo-watch.api-url}") String apiUrl,
            @Value("${repo-watch.token}") String token) {
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.hasToken = !token.isBlank();
        this.rest =
                RestClient.builder()
                        .baseUrl(apiUrl)
                        .requestFactory(factory)
                        .defaultHeader("Authorization", "Bearer " + token.strip())
                        .build();
    }

    public Listing list(String repo) {
        return parseListing(repo, query(LIST_QUERY, variables(repo)));
    }

    public Detail detail(String repo, int number) {
        var variables = new java.util.HashMap<>(variables(repo));
        variables.put("number", number);
        return parseDetail(query(DETAIL_QUERY, variables).path("issueOrPullRequest"));
    }

    private static Map<String, Object> variables(String repo) {
        String[] parts = repo.split("/", 2);
        return Map.of("owner", parts[0], "name", parts[1]);
    }

    private JsonNode query(String query, Map<String, Object> variables) {
        if (!hasToken) {
            throw new IllegalStateException("No GitHub token configured (set GITHUB_TOKEN).");
        }
        JsonNode response =
                rest.post()
                        .uri("/graphql")
                        .body(Map.of("query", query, "variables", variables))
                        .retrieve()
                        .body(JsonNode.class);
        if (response == null) {
            throw new IllegalStateException("GitHub returned an empty response");
        }
        JsonNode repository = response.path("data").path("repository");
        if (!repository.isObject()) {
            throw new IllegalStateException(
                    response.path("errors")
                            .path(0)
                            .path("message")
                            .asString("GitHub returned no repository"));
        }
        return repository;
    }

    static Listing parseListing(String repo, JsonNode repository) {
        var items = new ArrayList<Item>();
        boolean cutOff = false;
        for (String key : List.of("openPrs", "closedPrs", "openIssues", "closedIssues")) {
            JsonNode connection = repository.path(key);
            String type = key.endsWith("Prs") ? "pr" : "issue";
            for (JsonNode node : connection.path("nodes")) {
                items.add(parseItem(repo, type, node));
            }
            cutOff |= connection.path("totalCount").asInt(0) > connection.path("nodes").size();
        }
        return new Listing(List.copyOf(items), cutOff);
    }

    private static Item parseItem(String repo, String type, JsonNode node) {
        var labels = new ArrayList<Item.Label>();
        for (JsonNode label : node.path("labels").path("nodes")) {
            labels.add(
                    new Item.Label(
                            label.path("name").asString(""), label.path("color").asString("")));
        }
        return new Item(
                repo,
                type,
                node.path("number").asInt(),
                node.path("title").asString(""),
                node.path("url").asString(""),
                login(node),
                node.path("author").path("__typename").asString("").equals("Bot"),
                status(node),
                checks(
                        node.path("commits")
                                .path("nodes")
                                .path(0)
                                .path("commit")
                                .path("statusCheckRollup")
                                .path("state")
                                .asString("")),
                slug(node.path("reviewDecision").asString("")),
                List.copyOf(labels),
                node.path("comments").path("totalCount").asInt(0),
                node.path("createdAt").asString(""),
                node.path("updatedAt").asString(""));
    }

    private static String status(JsonNode node) {
        String state = node.path("state").asString("");
        if (state.equals("OPEN")) {
            return node.path("isDraft").asBoolean(false) ? "draft" : "open";
        }
        if (node.path("stateReason").asString("").equals("NOT_PLANNED")) {
            return "not-planned";
        }
        return slug(state);
    }

    private static String checks(String state) {
        return switch (state) {
            case "SUCCESS", "NEUTRAL", "SKIPPED" -> "success";
            case "FAILURE", "ERROR", "TIMED_OUT", "CANCELLED", "STARTUP_FAILURE" -> "failure";
            case "" -> "";
            default -> "pending";
        };
    }

    static Detail parseDetail(JsonNode node) {
        var checks = new ArrayList<Detail.Check>();
        for (JsonNode check :
                node.path("commits")
                        .path("nodes")
                        .path(0)
                        .path("commit")
                        .path("statusCheckRollup")
                        .path("contexts")
                        .path("nodes")) {
            // CheckRun has name/conclusion/status, the older StatusContext has context/state.
            String state =
                    check.path("conclusion")
                            .asString(
                                    check.path("state")
                                            .asString(check.path("status").asString("")));
            checks.add(
                    new Detail.Check(
                            check.path("name").asString(check.path("context").asString("")),
                            checks(state),
                            check.path("detailsUrl")
                                    .asString(check.path("targetUrl").asString(""))));
        }
        var comments = new ArrayList<Detail.Comment>();
        for (JsonNode comment : node.path("comments").path("nodes")) {
            comments.add(comment(comment, ""));
        }
        for (JsonNode review : node.path("reviews").path("nodes")) {
            String state = review.path("state").asString("");
            // A "COMMENTED" review without a body only wraps inline code comments.
            if (!state.equals("COMMENTED") || !review.path("bodyHTML").asString("").isBlank()) {
                comments.add(comment(review, slug(state)));
            }
        }
        comments.sort(Comparator.comparing(Detail.Comment::createdAt));
        return new Detail(
                node.path("bodyHTML").asString(""),
                node.path("additions").asInt(0),
                node.path("deletions").asInt(0),
                node.path("changedFiles").asInt(0),
                List.copyOf(checks),
                List.copyOf(comments));
    }

    private static Detail.Comment comment(JsonNode node, String kind) {
        return new Detail.Comment(
                login(node),
                kind,
                node.path("bodyHTML").asString(""),
                node.path("createdAt").asString(""));
    }

    /** Deleted accounts have no author. */
    private static String login(JsonNode node) {
        return node.path("author").path("login").asString("ghost");
    }

    private static String slug(String enumName) {
        return enumName.toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
