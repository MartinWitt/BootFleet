package io.github.martinwitt.codesweeper;

import io.github.martinwitt.codesweeper.ai.FixAgent;
import io.github.martinwitt.codesweeper.ai.TurnLoggerAdvisor;
import io.github.martinwitt.codesweeper.config.CodesweeperProperties;
import io.github.martinwitt.codesweeper.domain.TrustedRepo;
import io.github.martinwitt.codesweeper.github.GithubApiClient;
import io.github.martinwitt.codesweeper.process.BranchNaming;
import io.github.martinwitt.codesweeper.process.GitClient;
import io.github.martinwitt.codesweeper.sarif.SarifFinding;
import io.github.martinwitt.codesweeper.sarif.SarifParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * For every trusted repo: pull the latest Qodana SARIF, fix each not-yet-actioned finding, let the
 * judge gate it, run spotless + tests, and open a PR only if all of that holds. A human merges it.
 */
@Component
public class CodesweeperRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CodesweeperRunner.class);
    private final CodesweeperProperties properties;
    private final GithubApiClient githubApiClient;
    private final GitClient gitClient;
    private final SarifParser sarifParser;
    private final FixAgent fixAgent;
    private final TurnLoggerAdvisor turnLoggerAdvisor;
    private final String model;

    public CodesweeperRunner(
            CodesweeperProperties properties,
            GithubApiClient githubApiClient,
            GitClient gitClient,
            SarifParser sarifParser,
            FixAgent fixAgent,
            TurnLoggerAdvisor turnLoggerAdvisor,
            @Value("${spring.ai.ollama.chat.model}") String model) {
        this.properties = properties;
        this.githubApiClient = githubApiClient;
        this.gitClient = gitClient;
        this.sarifParser = sarifParser;
        this.fixAgent = fixAgent;
        this.turnLoggerAdvisor = turnLoggerAdvisor;
        this.model = model;
    }

    @Override
    public void run(ApplicationArguments args) {
        Path workspaceDir = Path.of(properties.workspaceDir());
        for (TrustedRepo repo : properties.repos()) {
            try {
                processRepo(workspaceDir, repo);
            } catch (Exception e) {
                log.error("codesweeper failed for {}", repo.fullName(), e);
            }
        }
    }

    private void processRepo(Path workspaceDir, TrustedRepo repo) throws IOException {
        Files.createDirectories(workspaceDir);
        Optional<Path> sarifFile =
                githubApiClient.downloadLatestSarif(
                        workspaceDir, repo, properties.sarifArtifactName());
        if (sarifFile.isEmpty()) {
            log.info("No SARIF available for {}, skipping", repo.fullName());
            return;
        }

        List<SarifFinding> findings;
        try (InputStream in = Files.newInputStream(sarifFile.get())) {
            findings = sarifParser.parse(in);
        }
        log.info("{} findings in {}", findings.size(), repo.fullName());
        if (findings.isEmpty()) {
            return;
        }

        // ponytail: local LLM fixes are slow (tens of seconds each) - pick one finding per run
        // instead of grinding through all of them, so the fix/judge loop stays fast to iterate on.
        // Pinning to one exact finding (via codesweeper.pinned-rule-id/-file-path) instead lets
        // several runs with different spring.ai.ollama.chat.model overrides all fix the same
        // finding, for a side-by-side model comparison.
        SarifFinding finding;
        if (properties.pinnedRuleId() != null && properties.pinnedFilePath() != null) {
            finding =
                    findings.stream()
                            .filter(
                                    f ->
                                            f.ruleId().equals(properties.pinnedRuleId())
                                                    && f.filePath()
                                                            .equals(properties.pinnedFilePath()))
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "No finding matches pinned "
                                                            + properties.pinnedRuleId()
                                                            + " in "
                                                            + properties.pinnedFilePath()));
        } else {
            finding = findings.get(ThreadLocalRandom.current().nextInt(findings.size()));
        }
        log.info(
                "Picked {} at {}:{} ({} of {} findings): {}",
                finding.ruleId(),
                finding.filePath(),
                finding.startLine(),
                findings.indexOf(finding) + 1,
                findings.size(),
                finding.message());

        Path checkout = gitClient.cloneOrUpdate(workspaceDir, repo);
        try {
            processFinding(checkout, repo, finding);
        } catch (Exception e) {
            log.error("Failed to process finding {} in {}", finding.ruleId(), repo.fullName(), e);
        } finally {
            gitClient.discardChanges(checkout);
        }
    }

    private void processFinding(Path checkout, TrustedRepo repo, SarifFinding finding) {
        String branch = BranchNaming.branchFor(finding, model);
        if (githubApiClient.prExistsForBranch(repo, branch)) {
            log.info("PR already exists for {} ({}), skipping", finding.ruleId(), branch);
            return;
        }

        if (!Files.isRegularFile(checkout.resolve(finding.filePath()))) {
            log.warn("{} no longer exists at {}, skipping", finding.filePath(), repo.fullName());
            return;
        }

        turnLoggerAdvisor.reset();
        fixAgent.forCheckout(checkout, repo).result(FixAgent.State.of(finding));
    }
}
