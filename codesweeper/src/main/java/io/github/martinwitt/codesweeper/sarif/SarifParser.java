package io.github.martinwitt.codesweeper.sarif;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Pulls the handful of fields codesweeper needs out of a SARIF 2.1.0 log, one entry per result. */
@Component
public class SarifParser {

    // ponytail: cap so one verbose rule can't blow up a small model's prompt
    private static final int MAX_DESCRIPTION_CHARS = 1500;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public List<SarifFinding> parse(InputStream sarifJson) throws IOException {
        JsonNode root = objectMapper.readTree(sarifJson);
        List<SarifFinding> findings = new ArrayList<>();
        for (JsonNode run : root.path("runs")) {
            Map<String, String> descriptions = ruleDescriptions(run.path("tool"));
            for (JsonNode result : run.path("results")) {
                SarifFinding finding = toFinding(result, descriptions);
                if (finding != null) {
                    findings.add(finding);
                }
            }
        }
        return findings;
    }

    /** Qodana lists its rules under tool.extensions, plain SARIF producers under tool.driver. */
    private static Map<String, String> ruleDescriptions(JsonNode tool) {
        List<JsonNode> components = new ArrayList<>();
        components.add(tool.path("driver"));
        tool.path("extensions").forEach(components::add);
        Map<String, String> descriptions = new HashMap<>();
        for (JsonNode component : components) {
            for (JsonNode rule : component.path("rules")) {
                String text = rule.path("fullDescription").path("text").asText("");
                if (text.length() > MAX_DESCRIPTION_CHARS) {
                    text = text.substring(0, MAX_DESCRIPTION_CHARS) + "...";
                }
                descriptions.put(rule.path("id").asText(), text);
            }
        }
        return descriptions;
    }

    private SarifFinding toFinding(JsonNode result, Map<String, String> descriptions) {
        JsonNode location = result.path("locations").path(0).path("physicalLocation");
        String filePath = location.path("artifactLocation").path("uri").asText(null);
        if (filePath == null) {
            return null;
        }
        String ruleId = result.path("ruleId").asText("");
        String message = result.path("message").path("text").asText("");
        int startLine = location.path("region").path("startLine").asInt(0);
        return new SarifFinding(
                ruleId, message, filePath, startLine, descriptions.getOrDefault(ruleId, ""));
    }
}
