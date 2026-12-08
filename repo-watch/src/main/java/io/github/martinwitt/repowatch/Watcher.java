package io.github.martinwitt.repowatch;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Polls the watched repositories and keeps the latest result in memory. */
@Service
public class Watcher {

    private static final Logger log = LoggerFactory.getLogger(Watcher.class);
    private static final Pattern REPO = Pattern.compile("[\\w.-]+/[\\w.-]+");

    /**
     * @param error why the last refresh failed, empty if it worked
     */
    public record RepoState(String repo, List<Item> items, boolean cutOff, String error) {}

    private final GitHubClient github;
    private final List<String> repos;
    private final Map<String, RepoState> states = new ConcurrentHashMap<>();
    private volatile Instant refreshedAt;

    public Watcher(GitHubClient github, @Value("${repo-watch.repos}") List<String> repos) {
        for (String repo : repos) {
            if (!REPO.matcher(repo).matches()) {
                throw new IllegalArgumentException("Not an owner/name repository: " + repo);
            }
        }
        this.github = github;
        this.repos = List.copyOf(repos);
    }

    // ponytail: in-memory only, a restart just polls again. Which items you have seen lives in the
    // browser.
    @Scheduled(fixedDelayString = "${repo-watch.refresh}")
    public synchronized void refresh() {
        for (String repo : repos) {
            try {
                var listing = github.list(repo);
                states.put(repo, new RepoState(repo, listing.items(), listing.cutOff(), ""));
            } catch (RuntimeException e) {
                log.warn("Refreshing {} failed", repo, e);
                var old = states.getOrDefault(repo, new RepoState(repo, List.of(), false, ""));
                states.put(repo, new RepoState(repo, old.items(), old.cutOff(), e.getMessage()));
            }
        }
        refreshedAt = Instant.now();
    }

    public List<String> repos() {
        return repos;
    }

    public List<RepoState> states() {
        return repos.stream().map(states::get).filter(java.util.Objects::nonNull).toList();
    }

    /** All items of all repositories, newest first. */
    public List<Item> items() {
        return states().stream()
                .flatMap(state -> state.items().stream())
                .sorted(Comparator.comparing(Item::createdAt).reversed())
                .toList();
    }

    /** Only items of watched repositories can be looked up. */
    public Optional<Item> find(String repo, int number) {
        return items().stream()
                .filter(item -> item.repo().equals(repo) && item.number() == number)
                .findFirst();
    }

    public String refreshedAt() {
        return refreshedAt == null ? "" : refreshedAt.toString();
    }
}
