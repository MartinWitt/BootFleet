package io.github.martinwitt.repowatch;

import java.util.List;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param repos watched repositories as {@code owner/name}
 * @param token GitHub token, empty if none is configured
 * @param apiUrl base URL of the GitHub API
 */
@ConfigurationProperties("repo-watch")
public record RepoWatchProperties(List<String> repos, String token, String apiUrl) {

    private static final Pattern REPO = Pattern.compile("[\\w.-]+/[\\w.-]+");

    public RepoWatchProperties {
        for (String repo : repos) {
            if (!REPO.matcher(repo).matches()) {
                throw new IllegalArgumentException("Not an owner/name repository: " + repo);
            }
        }
        repos = List.copyOf(repos);
    }
}
