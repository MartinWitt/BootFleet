package io.github.martinwitt.codesweeper.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.martinwitt.codesweeper.config.CodesweeperProperties;
import io.github.martinwitt.codesweeper.domain.TrustedRepo;
import io.github.martinwitt.codesweeper.github.GithubApiClient;
import io.github.martinwitt.codesweeper.process.GitClient;
import io.github.martinwitt.codesweeper.process.MavenClient;
import io.github.martinwitt.codesweeper.sarif.SarifFinding;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.chat.client.ChatClient;

/** Walks every path of the graph offline, with a scripted model instead of Ollama. */
class FixAgentTest {

    private static final String APPROVE = "{\"useful\": true, \"reason\": \"fine\"}";
    private static final String REJECT = "{\"useful\": false, \"reason\": \"deletes the check\"}";

    private final ScriptedChatModel model = new ScriptedChatModel().usage(10, 1);
    private final GitClient git = mock(GitClient.class);
    private final MavenClient maven = mock(MavenClient.class);
    private final GithubApiClient github = mock(GithubApiClient.class);

    @TempDir Path checkout;

    @BeforeEach
    void findingFileExists() throws IOException {
        Files.writeString(checkout.resolve("A.java"), "old");
    }

    private FixAgent.State run() {
        CodesweeperProperties properties =
                new CodesweeperProperties(
                        null, null, null, "fix {ruleId}", "judge {diff}", List.of(), null, null);
        TurnLoggerAdvisor advisor = new TurnLoggerAdvisor();
        ChatClient client = ChatClient.builder(model).defaultAdvisors(advisor).build();
        FixAgent agent =
                new FixAgent(
                        new FixerService(client, properties),
                        new JudgeService(client, properties),
                        git,
                        maven,
                        github,
                        advisor,
                        "test:1b");
        return agent.forCheckout(checkout, new TrustedRepo("o/r", "master", "q.yml"))
                .result(FixAgent.State.of(new SarifFinding("Rule", "msg", "A.java", 1, "desc")))
                .output();
    }

    private void fixerChangesAFile() {
        when(git.changedFiles(checkout)).thenReturn(List.of("A.java"));
        when(git.changesLine(checkout, "A.java", 1)).thenReturn(true);
        when(git.diff(checkout)).thenReturn("-a +b");
    }

    @Test
    void fixerEditsViaToolAndApprovedGreenFixBecomesAPr() {
        fixerChangesAFile();
        when(maven.test(any(), any())).thenReturn(Optional.empty());
        when(github.createPr(any(), any(), any(), any())).thenReturn("url");
        model.replyWithToolCall(
                        "editFile",
                        "{\"relativePath\":\"A.java\",\"oldText\":\"old\",\"newText\":\"new\"}")
                .reply("fixed")
                .reply(APPROVE);

        assertThat(run().prUrl()).isEqualTo("url");
        assertThat(checkout.resolve("A.java")).hasContent("new");
        // three model calls with 10 prompt + 1 completion tokens each
        verify(github).createPr(any(), any(), any(), contains("30 prompt + 3 completion"));
    }

    @Test
    void rejectionIsFedBackIntoOneRetry() {
        fixerChangesAFile();
        model.reply("first").reply(REJECT).reply("second").reply(REJECT);

        assertThat(run().attempts()).isEqualTo(FixAgent.MAX_FIX_ATTEMPTS);
        assertThat(model.getPrompts().get(2).getContents()).contains("deletes the check");
        // isolated subagents: the retry does not carry the first attempt's conversation
        assertThat(model.getPrompts().get(2).getInstructions()).hasSize(1);
        verify(git).discardChanges(checkout);
        verify(git, never()).push(any(), any());
    }

    @Test
    void fixBesideTheReportedLineIsRetriedWithoutAskingTheJudge() {
        when(git.changedFiles(checkout)).thenReturn(List.of("A.java"));
        when(git.changesLine(checkout, "A.java", 1)).thenReturn(false);
        model.reply("first").reply("second");

        FixAgent.State result = run();

        assertThat(result.attempts()).isEqualTo(FixAgent.MAX_FIX_ATTEMPTS);
        assertThat(result.verdict().useful()).isFalse();
        // only the two fixer calls - the judge model was never asked
        assertThat(model.getPrompts()).hasSize(2);
        assertThat(model.getPrompts().get(1).getContents()).contains("did not change line 1");
        verify(maven, never()).test(any(), any());
    }

    @Test
    void noChangeSkipsTheJudge() {
        when(git.changedFiles(checkout)).thenReturn(List.of());
        model.reply("not safe to fix");

        assertThat(run().verdict()).isNull();
        assertThat(model.getPrompts()).hasSize(1);
    }

    @Test
    void failingBuildIsRetriedWithMavenErrorsWithoutAskingTheJudge() {
        fixerChangesAFile();
        when(maven.test(any(), any())).thenReturn(Optional.of("cannot find symbol: class Map"));
        model.reply("first").reply("second");

        FixAgent.State result = run();

        assertThat(result.prUrl()).isNull();
        assertThat(result.attempts()).isEqualTo(FixAgent.MAX_FIX_ATTEMPTS);
        // only the two fixer calls - the judge model was never asked
        assertThat(model.getPrompts()).hasSize(2);
        assertThat(model.getPrompts().get(1).getContents()).contains("cannot find symbol");
        verify(git, never()).push(any(), any());
    }
}
