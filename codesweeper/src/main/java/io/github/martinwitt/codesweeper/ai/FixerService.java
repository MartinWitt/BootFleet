package io.github.martinwitt.codesweeper.ai;

import io.github.martinwitt.codesweeper.config.CodesweeperProperties;
import io.github.martinwitt.codesweeper.sarif.SarifFinding;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.stereotype.Service;

@Service
public class FixerService {

    private final ChatClient chatClient;
    private final String promptTemplate;

    public FixerService(ChatClient chatClient, CodesweeperProperties properties) {
        this.chatClient = chatClient;
        this.promptTemplate = properties.fixerPrompt();
    }

    /**
     * Lets the model read and fix files itself via {@link ReadOnlyFileTools} and {@link
     * WriteFileTools}, scoped to checkout.
     *
     * <p>Deliberately plain text, not structured output: a JSON-schema response format gives the
     * model an easy way to satisfy the schema by just describing a fix in prose instead of actually
     * calling a file tool - observed happening on both a 3B and a 9B model.
     */
    Agent<String, String> agent(Path checkout) {
        return ChatClientAgent.of(
                chatClient
                        .mutate()
                        .defaultTools(new ReadOnlyFileTools(checkout), new WriteFileTools(checkout))
                        .build());
    }

    /**
     * @param snippet the numbered source lines around the finding, inlined so the model does not
     *     spend a whole turn reading the file first
     * @param previousAttemptRejection the judge's reason for rejecting a prior attempt at this same
     *     finding, or null for a first attempt - fed back in so a retry doesn't repeat the mistake
     */
    String prompt(SarifFinding finding, String snippet, String previousAttemptRejection) {
        String prompt =
                new PromptTemplate(promptTemplate)
                        .render(
                                Map.of(
                                        "ruleId", finding.ruleId(),
                                        "ruleDescription", finding.ruleDescription(),
                                        "message", finding.message(),
                                        "filePath", finding.filePath(),
                                        "startLine", finding.startLine(),
                                        "snippet", snippet));
        if (previousAttemptRejection != null) {
            prompt =
                    """
                    Your previous attempt at this exact fix was reviewed and rejected for this \
                    reason: %s

                    Try again, taking that into account.

                    %s\
                    """
                            .formatted(previousAttemptRejection, prompt);
        }
        return prompt;
    }
}
