package io.github.martinwitt.codesweeper.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

class FileToolsRegistrationTest {

    @TempDir Path checkout;

    @Test
    void fixerToolsExposeAllFourToolNames() {
        MethodToolCallbackProvider provider =
                MethodToolCallbackProvider.builder()
                        .toolObjects(new ReadOnlyFileTools(checkout), new WriteFileTools(checkout))
                        .build();

        assertThat(Arrays.stream(provider.getToolCallbacks()).map(ToolCallback::getToolDefinition))
                .extracting(def -> def.name())
                .containsExactlyInAnyOrder("listFiles", "searchFiles", "readFile", "editFile");
    }

    @Test
    void readFileReturnsOnlyTheRequestedClampedWindow() throws Exception {
        Files.writeString(checkout.resolve("A.java"), "a\nb\nc\nd\n");
        ReadOnlyFileTools tools = new ReadOnlyFileTools(checkout);

        assertThat(tools.readFile("A.java", 2, 3)).isEqualTo("2\tb\n3\tc\n[lines 2-3 of 4]");
        assertThat(tools.readFile("A.java", -5, 1)).isEqualTo("1\ta\n[lines 1-1 of 4]");
        assertThat(tools.readFile("A.java", 3, 999)).endsWith("[lines 3-4 of 4]");
    }
}
