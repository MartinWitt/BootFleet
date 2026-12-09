package io.github.martinwitt.codesweeper.ai;

import io.github.martinwitt.codesweeper.domain.TrustedRepo;
import io.github.martinwitt.codesweeper.github.GithubApiClient;
import io.github.martinwitt.codesweeper.process.BranchNaming;
import io.github.martinwitt.codesweeper.process.GitClient;
import io.github.martinwitt.codesweeper.process.MavenClient;
import io.github.martinwitt.codesweeper.process.ModulePath;
import io.github.martinwitt.codesweeper.sarif.SarifFinding;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.ExecutionContextPropagation;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.graph.Graph;
import org.springframework.ai.graph.Node;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fixes one finding as a graph:
 *
 * <pre>
 * start -> fix -> scope -> test -> judge -> publish -> end
 *           ^       |       |       |
 *           +-------+-------+-------+  rejected, attempts left
 * </pre>
 *
 * Scope and test are deterministic checks that run before the model judge: the fix must touch only
 * the finding's file, change the reported line itself, and build with green tests - a failing build
 * goes back to the fixer with Maven's errors. Every other outcome (no change, last rejection) goes
 * straight to end. Fixer and judge are subagents with isolated conversations, so the judge never
 * sees the fixer's reasoning. Publishing opens a PR for a human to merge. The graph may leave the
 * checkout dirty - the caller discards it.
 */
@Component
public class FixAgent {

    private static final Logger log = LoggerFactory.getLogger(FixAgent.class);
    static final int MAX_FIX_ATTEMPTS = 2;
    private static final int SNIPPET_CONTEXT_LINES = 8;

    /** What flows along the edges. */
    public record State(
            SarifFinding finding,
            int attempts,
            boolean changed,
            String explanation,
            JudgeVerdict verdict,
            boolean testsPassed,
            String prUrl,
            long fixSeconds,
            long judgeSeconds) {

        public static State of(SarifFinding finding) {
            return new State(finding, 0, false, null, null, false, null, 0, 0);
        }

        State fixed(String newExplanation, boolean hasChanges, long seconds) {
            return new State(
                    finding,
                    attempts + 1,
                    hasChanges,
                    newExplanation,
                    verdict,
                    false,
                    null,
                    fixSeconds + seconds,
                    judgeSeconds);
        }

        State judged(JudgeVerdict newVerdict, long seconds) {
            return new State(
                    finding,
                    attempts,
                    changed,
                    explanation,
                    newVerdict,
                    false,
                    null,
                    fixSeconds,
                    judgeSeconds + seconds);
        }

        State tested(boolean passed) {
            return new State(
                    finding,
                    attempts,
                    changed,
                    explanation,
                    verdict,
                    passed,
                    null,
                    fixSeconds,
                    judgeSeconds);
        }

        State published(String url) {
            return new State(
                    finding,
                    attempts,
                    changed,
                    explanation,
                    verdict,
                    testsPassed,
                    url,
                    fixSeconds,
                    judgeSeconds);
        }
    }

    private final FixerService fixerService;
    private final JudgeService judgeService;
    private final GitClient gitClient;
    private final MavenClient mavenClient;
    private final GithubApiClient githubApiClient;
    private final TurnLoggerAdvisor turnLoggerAdvisor;
    private final String model;

    public FixAgent(
            FixerService fixerService,
            JudgeService judgeService,
            GitClient gitClient,
            MavenClient mavenClient,
            GithubApiClient githubApiClient,
            TurnLoggerAdvisor turnLoggerAdvisor,
            @Value("${spring.ai.ollama.chat.model}") String model) {
        this.fixerService = fixerService;
        this.judgeService = judgeService;
        this.gitClient = gitClient;
        this.mavenClient = mavenClient;
        this.githubApiClient = githubApiClient;
        this.turnLoggerAdvisor = turnLoggerAdvisor;
        this.model = model;
    }

    /** One agent per checkout, because the file tools are scoped to it. */
    public Agent<State, State> forCheckout(Path checkout, TrustedRepo repo) {
        Agent<String, String> fixer = fixerService.agent(checkout);
        Agent<String, JudgeVerdict> judge = judgeService.agent(checkout);

        Node<State, State> fix = node("fix", (s, ctx) -> fix(s, ctx, fixer, checkout));
        Node<State, State> scope = node("scope", (s, ctx) -> scope(s, checkout));
        Node<State, State> review = node("judge", (s, ctx) -> judge(s, ctx, judge, checkout));
        Node<State, State> test = node("test", (s, ctx) -> test(s, checkout));
        Node<State, State> publish = node("publish", (s, ctx) -> publish(s, checkout, repo));

        // Outgoing edges are tried in the order they are added
        Graph<State, State> graph =
                Graph.builder()
                        .inputType(State.class)
                        .outputType(State.class)
                        .build(
                                g ->
                                        g.edge(g.start, fix)
                                                .conditionalEdge(fix, scope, State::changed)
                                                .edge(fix, g.end)
                                                .conditionalEdge(
                                                        scope, test, s -> s.verdict() == null)
                                                .conditionalEdge(
                                                        scope,
                                                        fix,
                                                        s -> s.attempts() < MAX_FIX_ATTEMPTS)
                                                .edge(scope, g.end)
                                                .conditionalEdge(test, review, State::testsPassed)
                                                .conditionalEdge(
                                                        test,
                                                        fix,
                                                        s -> s.attempts() < MAX_FIX_ATTEMPTS)
                                                .edge(test, g.end)
                                                .conditionalEdge(
                                                        review, publish, s -> s.verdict().useful())
                                                .conditionalEdge(
                                                        review,
                                                        fix,
                                                        s -> s.attempts() < MAX_FIX_ATTEMPTS)
                                                .edge(review, g.end)
                                                .edge(publish, g.end));
        return GraphAgent.builder(graph).build();
    }

    private static Node<State, State> node(
            String name, BiFunction<State, ExecutionContext, State> action) {
        return AgentNodes.builder(name)
                .inputType(State.class)
                .outputType(State.class)
                .action(action)
                .build();
    }

    private State fix(State s, ExecutionContext ctx, Agent<String, String> fixer, Path checkout) {
        SarifFinding finding = s.finding();
        String rejection = null;
        if (s.verdict() != null) {
            gitClient.discardChanges(checkout);
            rejection = s.verdict().reason();
        }
        log.info(
                "Asking fixer to fix {} in {} (attempt {}/{})",
                finding.ruleId(),
                finding.filePath(),
                s.attempts() + 1,
                MAX_FIX_ATTEMPTS);
        long start = System.currentTimeMillis();
        String snippet =
                ReadOnlyFileTools.numberedLines(
                        checkout.resolve(finding.filePath()),
                        finding.startLine() - SNIPPET_CONTEXT_LINES,
                        finding.startLine() + SNIPPET_CONTEXT_LINES);
        String explanation =
                fixer.nestedResult(
                                fixerService.prompt(finding, snippet, rejection),
                                ctx,
                                "fixer",
                                ExecutionContextPropagation.ISOLATED)
                        .output();
        long seconds = (System.currentTimeMillis() - start) / 1000;
        log.info("Fixer finished {} in {}s: {}", finding.ruleId(), seconds, explanation);
        boolean changed = !gitClient.changedFiles(checkout).isEmpty();
        if (!changed) {
            log.warn(
                    "Fixer made no changes for {} - it explained a fix but never wrote one,"
                            + " skipping judge",
                    finding.ruleId());
        }
        return s.fixed(explanation, changed, seconds);
    }

    /**
     * Rejects fixes that wander off the finding before a model ever reviews them - e.g. PR #320
     * added null checks below a flagged parameter instead of annotating it, and the judge waved it
     * through. Clears the verdict on success so a stale rejection from the previous attempt can't
     * route around the judge.
     */
    // ponytail: "must change the reported line" fits every rule Qodana reports for this repo today;
    // relax it per rule if one shows up whose fix legitimately lives elsewhere.
    private State scope(State s, Path checkout) {
        SarifFinding finding = s.finding();
        List<String> changed = gitClient.changedFiles(checkout);
        String problem = null;
        if (!changed.equals(List.of(finding.filePath()))) {
            problem =
                    """
                    The fix changed %s, but only %s may change.\
                    """
                            .formatted(changed, finding.filePath());
        } else if (!gitClient.changesLine(checkout, finding.filePath(), finding.startLine())) {
            problem =
                    """
                    The fix did not change line %d of %s, where the finding is reported, \
                    so the finding is still there.\
                    """
                            .formatted(finding.startLine(), finding.filePath());
        }
        if (problem == null) {
            return s.judged(null, 0);
        }
        log.info("Scope check rejected fix for {}: {}", finding.ruleId(), problem);
        return s.judged(new JudgeVerdict(false, problem), 0);
    }

    private State judge(
            State s, ExecutionContext ctx, Agent<String, JudgeVerdict> judge, Path checkout) {
        long start = System.currentTimeMillis();
        JudgeVerdict verdict =
                judge.nestedResult(
                                judgeService.prompt(s.finding(), gitClient.diff(checkout)),
                                ctx,
                                "reviewer",
                                ExecutionContextPropagation.ISOLATED)
                        .output();
        long seconds = (System.currentTimeMillis() - start) / 1000;
        log.info(
                "Judge {} fix for {} (attempt {}/{}): {}",
                verdict.useful() ? "approved" : "rejected",
                s.finding().ruleId(),
                s.attempts(),
                MAX_FIX_ATTEMPTS,
                verdict.reason());
        return s.judged(verdict, seconds);
    }

    private State test(State s, Path checkout) {
        Set<String> modules =
                gitClient.changedFiles(checkout).stream()
                        .map(f -> ModulePath.moduleFor(checkout, f).orElse(null))
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        modules.forEach(module -> mavenClient.spotlessApply(checkout, module));
        for (String module : modules) {
            Optional<String> failure = mavenClient.test(checkout, module);
            if (failure.isPresent()) {
                log.info(
                        "Tests failed for fix on {} (module {}), rejecting",
                        s.finding().ruleId(),
                        module == null ? "<repo root>" : module);
                // a rejecting verdict sends Maven's errors back to the fixer like a judge rejection
                return s.judged(
                        new JudgeVerdict(
                                false,
                                "The fix does not build or its tests fail:\n" + failure.get()),
                        0);
            }
        }
        return s.tested(true);
    }

    private State publish(State s, Path checkout, TrustedRepo repo) {
        SarifFinding finding = s.finding();
        String branch = BranchNaming.branchFor(finding, model);
        String subject = "fix: " + finding.ruleId() + " in " + finding.filePath();
        gitClient.createBranch(checkout, branch);
        gitClient.commitAll(checkout, subject + " (" + model + ")");
        gitClient.push(checkout, branch);
        String prUrl =
                githubApiClient.createPr(repo, branch, subject + " [" + model + "]", prBody(s));
        log.info("Opened PR for {}: {}", finding.ruleId(), prUrl);
        return s.published(prUrl);
    }

    private String prBody(State s) {
        return """
        Auto-generated by codesweeper from a Qodana finding.

        **Rule:** %s
        **Message:** %s
        **File:** %s:%d

        **Fix explanation:** %s

        **Judge verdict:** %s

        **Model:** %s
        **Tokens used:** %d prompt + %d completion = %d total
        **Timing:** %ds fixer + %ds judge = %ds total
        """
                .formatted(
                        s.finding().ruleId(),
                        s.finding().message(),
                        s.finding().filePath(),
                        s.finding().startLine(),
                        s.explanation(),
                        s.verdict().reason(),
                        turnLoggerAdvisor.getModel(),
                        turnLoggerAdvisor.getPromptTokens(),
                        turnLoggerAdvisor.getCompletionTokens(),
                        turnLoggerAdvisor.getTotalTokens(),
                        s.fixSeconds(),
                        s.judgeSeconds(),
                        s.fixSeconds() + s.judgeSeconds());
    }
}
