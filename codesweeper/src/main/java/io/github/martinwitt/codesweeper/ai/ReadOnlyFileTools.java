package io.github.martinwitt.codesweeper.ai;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Read-only file access for models that must inspect a checkout without being able to mutate it -
 * e.g. the judge, which reviews a fix rather than making one. Scoped to one repo checkout; every
 * path is resolved and checked against escaping it, since the paths come from model output.
 */
public class ReadOnlyFileTools {

    private static final Logger log = LoggerFactory.getLogger(ReadOnlyFileTools.class);
    // Small caps on purpose: every tool result stays in the context for all later turns, and on CPU
    // inference re-reading a bloated context is what makes a run slow. The @Tool descriptions
    // repeat these numbers.
    private static final int MAX_SEARCH_MATCHES = 50;
    private static final int MAX_LIST_ENTRIES = 100;
    static final int MAX_READ_LINES = 120;

    private final Path checkout;

    public ReadOnlyFileTools(Path checkout) {
        this.checkout = checkout.normalize();
    }

    @Tool(
            description =
                    """
                    Lists files under a directory in the repo checkout, relative to the repo \
                    root, recursively. Skips .git and target directories. Returns at most \
                    100 entries - list a narrower directory for more.
                    """)
    public String listFiles(
            @ToolParam(description = "Directory to list, relative to repo root; \"\" for the root")
                    String relativeDir) {
        log.info("tool call: listFiles(\"{}\")", relativeDir);
        Path dir = resolve(relativeDir.isBlank() ? "." : relativeDir);
        if (!Files.isDirectory(dir)) {
            return "Not a directory: " + relativeDir;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            List<String> files =
                    walk.filter(Files::isRegularFile)
                            .filter(this::notInIgnoredDir)
                            .map(p -> checkout.relativize(p).toString())
                            .limit(MAX_LIST_ENTRIES + 1)
                            .toList();
            if (files.size() > MAX_LIST_ENTRIES) {
                return """
                %s
                ... more files not shown, list a narrower directory\
                """
                        .formatted(String.join("\n", files.subList(0, MAX_LIST_ENTRIES)));
            }
            return String.join("\n", files);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Tool(
            description =
                    """
                    Searches file contents under a directory in the repo checkout for a \
                    regex pattern, recursively. Skips .git and target directories and binary \
                    files. Returns at most 50 matches as "path:lineNumber: line content", \
                    useful for finding other callers or usages before fixing a finding.
                    """)
    public String searchFiles(
            @ToolParam(description = "Java regex pattern to search for") String pattern,
            @ToolParam(
                            description =
                                    "Directory to search under, relative to repo root; \"\" for the"
                                            + " root")
                    String relativeDir) {
        log.info("tool call: searchFiles(\"{}\", \"{}\")", pattern, relativeDir);
        Path dir = resolve(relativeDir.isBlank() ? "." : relativeDir);
        if (!Files.isDirectory(dir)) {
            return "Not a directory: " + relativeDir;
        }
        Pattern regex;
        try {
            regex = Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            return "Invalid pattern: " + e.getMessage();
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            List<String> matches =
                    walk.filter(Files::isRegularFile)
                            .filter(this::notInIgnoredDir)
                            .flatMap(p -> grep(p, regex))
                            .limit(MAX_SEARCH_MATCHES)
                            .toList();
            log.info("tool result: searchFiles found {} match(es)", matches.size());
            return matches.isEmpty() ? "No matches" : String.join("\n", matches);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Tool(
            description =
                    """
                    Reads lines fromLine to toLine (1-based, inclusive) of a file in the \
                    repo checkout, at most 120 lines per call. Each line is prefixed with \
                    its line number followed by a tab, e.g. "12\\tSystem.out.println();", so \
                    it can be matched against a finding's reported line number. The last \
                    line says how many lines the file has.
                    """)
    public String readFile(
            @ToolParam(description = "File path relative to the repo root") String relativePath,
            @ToolParam(description = "First line to read, 1-based") int fromLine,
            @ToolParam(description = "Last line to read, inclusive") int toLine) {
        log.info("tool call: readFile(\"{}\", {}, {})", relativePath, fromLine, toLine);
        return numberedLines(resolve(relativePath), fromLine, toLine);
    }

    /** Lines fromLine..toLine of file, clamped to the file and to {@link #MAX_READ_LINES}. */
    static String numberedLines(Path file, int fromLine, int toLine) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int from = Math.max(1, fromLine);
        int to = Math.min(lines.size(), Math.min(toLine, from + MAX_READ_LINES - 1));
        if (from > to) {
            return "No lines in that range; the file has " + lines.size() + " lines";
        }
        String numbered =
                IntStream.rangeClosed(from, to)
                        .mapToObj(i -> i + "\t" + lines.get(i - 1))
                        .collect(Collectors.joining("\n"));
        return """
        %s
        [lines %d-%d of %d]\
        """
                .formatted(numbered, from, to, lines.size());
    }

    private Stream<String> grep(Path file, Pattern regex) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return Stream.empty(); // binary or unreadable file - skip
        }
        String relativePath = checkout.relativize(file).toString();
        return IntStream.range(0, lines.size())
                .filter(i -> regex.matcher(lines.get(i)).find())
                .mapToObj(i -> relativePath + ":" + (i + 1) + ": " + lines.get(i).strip());
    }

    private boolean notInIgnoredDir(Path p) {
        String path = p.toString();
        return !path.contains(File.separator + ".git" + File.separator)
                && !path.contains(File.separator + "target" + File.separator);
    }

    private Path resolve(String relativePath) {
        Path target = checkout.resolve(relativePath).normalize();
        if (!target.startsWith(checkout)) {
            throw new IllegalArgumentException("Path escapes checkout: " + relativePath);
        }
        return target;
    }
}
