package io.github.martinwitt.repowatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"repo-watch.refresh=1h", "repo-watch.repos=INRIA/spoon"})
class RepoWatchTest {

    private static final String LISTING =
            """
            {"openPrs": {"totalCount": 1, "nodes": [{
               "number": 7, "title": "Fix <the> thing", "state": "OPEN", "isDraft": true,
               "url": "https://github.com/INRIA/spoon/pull/7",
               "createdAt": "2026-01-02T00:00:00Z", "updatedAt": "2026-01-03T00:00:00Z",
               "author": {"login": "renovate", "__typename": "Bot"},
               "reviewDecision": "CHANGES_REQUESTED",
               "labels": {"nodes": [{"name": "bug", "color": "ff0000"}]},
               "comments": {"totalCount": 2},
               "commits": {"nodes": [{"commit": {"statusCheckRollup": {"state": "ERROR"}}}]}}]},
             "closedPrs": {"nodes": []},
             "openIssues": {"totalCount": 200, "nodes": []},
             "closedIssues": {"nodes": [{
               "number": 3, "title": "Old", "state": "CLOSED", "stateReason": "NOT_PLANNED",
               "createdAt": "2025-01-01T00:00:00Z", "updatedAt": "2025-01-01T00:00:00Z",
               "author": null, "reviewDecision": null}]}}
            """;

    private static final String DETAIL =
            """
            {"bodyHTML": "<p>Body</p>",
             "comments": {"nodes": [{"author": {"login": "b"}, "bodyHTML": "later",
                                     "createdAt": "2026-01-05T00:00:00Z"}]},
             "reviews": {"nodes": [
               {"author": {"login": "a"}, "state": "APPROVED", "bodyHTML": "",
                "createdAt": "2026-01-04T00:00:00Z"},
               {"author": {"login": "c"}, "state": "COMMENTED", "bodyHTML": "",
                "createdAt": "2026-01-04T00:00:00Z"}]},
             "commits": {"nodes": [{"commit": {"statusCheckRollup": {"contexts": {"nodes": [
               {"name": "build", "status": "IN_PROGRESS", "conclusion": null},
               {"context": "ci/legacy", "state": "SUCCESS"}]}}}}]}}
            """;

    @MockitoBean GitHubClient github;
    @Autowired Watcher watcher;
    @Autowired WebApplicationContext context;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void parsesStatusChecksAndReviews() {
        var listing = GitHubClient.parseListing("INRIA/spoon", json.readTree(LISTING));

        assertThat(listing.cutOff()).isTrue();
        assertThat(listing.items())
                .extracting(Item::status, Item::checks, Item::review, Item::author, Item::bot)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                "draft", "failure", "changes-requested", "renovate", true),
                        org.assertj.core.groups.Tuple.tuple("not-planned", "", "", "ghost", false));

        var detail = GitHubClient.parseDetail(json.readTree(DETAIL));
        assertThat(detail.comments()).extracting(Detail.Comment::author).containsExactly("a", "b");
        assertThat(detail.checks())
                .extracting(Detail.Check::state)
                .containsExactly("pending", "success");
    }

    @Test
    void rendersListAndDetailOnlyForWatchedItems() throws Exception {
        when(github.list(anyString()))
                .thenReturn(GitHubClient.parseListing("INRIA/spoon", json.readTree(LISTING)));
        when(github.detail("INRIA/spoon", 7))
                .thenReturn(GitHubClient.parseDetail(json.readTree(DETAIL)));
        watcher.refresh();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();

        var page = mvc.perform(get("/")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(page.getContentAsString()).contains("Fix &lt;the&gt; thing", "--c: #ff0000");
        assertThat(page.getHeader("Content-Security-Policy")).contains("default-src 'self'");
        mvc.perform(get("/board")).andExpect(status().isOk());

        var detail = mvc.perform(get("/item/INRIA/spoon/7")).andExpect(status().isOk()).andReturn();
        assertThat(detail.getResponse().getContentAsString()).contains("<p>Body</p>", "ci/legacy");
        mvc.perform(get("/item/someone/private/7")).andExpect(status().isNotFound());
    }
}
