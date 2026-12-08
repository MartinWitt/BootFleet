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

/**
 * Hard gate between a proposed fix and the test/PR steps - a fix only proceeds if the judge finds
 * it genuinely correct.
 */
@Service
public class JudgeService {

    private final ChatClient chatClient;
    private final String promptTemplate;

    public JudgeService(ChatClient chatClient, CodesweeperProperties properties) {
        this.chatClient = chatClient;
        this.promptTemplate = properties.judgePrompt();
    }

    Agent<String, JudgeVerdict> agent(Path checkout) {
        return ChatClientAgent.of(
                chatClient.mutate().defaultTools(new ReadOnlyFileTools(checkout)).build(),
                JudgeVerdict.class);
    }

    String prompt(SarifFinding finding, String diff) {
        return new PromptTemplate(promptTemplate)
                .render(
                        Map.of(
                                "ruleId", finding.ruleId(),
                                "ruleDescription", finding.ruleDescription(),
                                "message", finding.message(),
                                "filePath", finding.filePath(),
                                "diff", diff));
    }
}
