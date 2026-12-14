package io.github.martinwitt.imagedetector.service;

import io.github.martinwitt.imagedetector.ImageDetectorProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.kohsuke.github.GHIssueState;
import org.kohsuke.github.GHPullRequest;
import org.kohsuke.github.GHRepository;
import org.kohsuke.github.GitHub;
import org.springframework.stereotype.Service;

/**
 * Opens a PR in the GitOps repo that bumps one Helm dependency version in
 * apps/&lt;app&gt;/Chart.yaml.
 */
@Service
public class UpdatePullRequestService {
    private static final Pattern ENTRY_START = Pattern.compile("^\\s*-\\s+\\S");

    private final ImageDetectorProperties properties;
    private final GitHub gitHub;

    public UpdatePullRequestService(ImageDetectorProperties properties, GitHub gitHub) {
        this.properties = properties;
        this.gitHub = gitHub;
    }

    /** Returns the PR URL (an already open PR for the same update is reused). */
    public String createPr(String app, String dep, String oldVersion, String newVersion)
            throws IOException {
        GHRepository repo = gitHub.getRepository(properties.getRepo());
        String base = properties.getBranch();
        String branch = "image-update/" + slug(app) + "-" + slug(dep) + "-" + slug(newVersion);

        for (GHPullRequest pr :
                repo.queryPullRequests()
                        .state(GHIssueState.OPEN)
                        .head(repo.getOwnerName() + ":" + branch)
                        .list()) {
            return pr.getHtmlUrl().toString();
        }

        String path = "apps/" + app + "/Chart.yaml";
        // re-read from the base branch: the dashboard view may be stale
        String content;
        try (var in = repo.getFileContent(path, base).read()) {
            content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String updated = bumpVersion(content, dep, oldVersion, newVersion);

        String sha = repo.getRef("heads/" + base).getObject().getSha();
        repo.createRef("refs/heads/" + branch, sha);
        String title = "chore(" + app + "): bump " + dep + " " + oldVersion + " -> " + newVersion;
        repo.getFileContent(path, branch).update(updated, title, branch);
        return repo.createPullRequest(
                        title,
                        branch,
                        base,
                        "Bumps Helm dependency `"
                                + dep
                                + "` of `"
                                + app
                                + "` from `"
                                + oldVersion
                                + "` to `"
                                + newVersion
                                + "`.\n\nCreated from the image-update-detector UI.")
                .getHtmlUrl()
                .toString();
    }

    /**
     * Line-based edit so comments and formatting survive. Throws unless exactly one version line of
     * the named dependency matches oldVersion.
     */
    static String bumpVersion(String yaml, String dep, String oldVersion, String newVersion) {
        String[] lines = yaml.split("\\R", -1);
        String eol = yaml.contains("\r\n") ? "\r\n" : "\n";
        Pattern name =
                Pattern.compile(
                        "^\\s*(?:-\\s+)?name:\\s*[\"']?"
                                + Pattern.quote(dep)
                                + "[\"']?\\s*(#.*)?$");
        Pattern version =
                Pattern.compile(
                        "^(\\s*(?:-\\s+)?version:\\s*)([\"']?)"
                                + Pattern.quote(oldVersion)
                                + "\\2(\\s*(?:#.*)?)$");

        int replaced = 0;
        int start = 0;
        while (start < lines.length) {
            int end = start + 1;
            while (end < lines.length && !ENTRY_START.matcher(lines[end]).find()) end++;
            List<Integer> versionLines = new ArrayList<>();
            boolean named = false;
            for (int i = start; i < end; i++) {
                named = named || name.matcher(lines[i]).matches();
                if (version.matcher(lines[i]).matches()) versionLines.add(i);
            }
            if (named) {
                for (int i : versionLines) {
                    Matcher m = version.matcher(lines[i]);
                    m.matches();
                    lines[i] = m.group(1) + m.group(2) + newVersion + m.group(2) + m.group(3);
                    replaced++;
                }
            }
            start = end;
        }
        if (replaced != 1) {
            throw new IllegalStateException(
                    "Expected exactly one '"
                            + dep
                            + "' version "
                            + oldVersion
                            + " in Chart.yaml, found "
                            + replaced);
        }
        return String.join(eol, lines);
    }

    private static final Pattern SLUG_PATTERN = Pattern.compile("[^a-z0-9.]+");

    private static String slug(String s) {
        return SLUG_PATTERN.matcher(s.toLowerCase()).replaceAll("-");
    }
}
