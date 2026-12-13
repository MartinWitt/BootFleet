package io.github.martinwitt.codesweeper.process;

import io.github.martinwitt.codesweeper.sarif.SarifFinding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Deterministic branch name per finding and model, so re-running codesweeper doesn't open duplicate
 * PRs for the same finding fixed by the same model - while still letting different models produce
 * separate, comparable PRs for the same finding.
 */
public final class BranchNaming {

    private BranchNaming() {}

    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");
    private static final Pattern NON_ALPHANUMERIC_MODEL = Pattern.compile("[^a-z0-9]+");

    public static String branchFor(SarifFinding finding, String model) {
        String slug = NON_ALPHANUMERIC.matcher(finding.ruleId().toLowerCase()).replaceAll("-");
        String modelSlug = NON_ALPHANUMERIC_MODEL.matcher(model.toLowerCase()).replaceAll("-");
        String hash = shortHash(finding.filePath() + ":" + finding.startLine() + ":" + model);
        return "codesweeper/" + slug + "-" + modelSlug + "-" + hash;
    }

    private static String shortHash(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
