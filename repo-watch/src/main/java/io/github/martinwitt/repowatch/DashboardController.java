package io.github.martinwitt.repowatch;

import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.context.annotation.ImportRuntimeHints;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;

@Controller
@ImportRuntimeHints(DashboardController.TemplateHints.class)
public class DashboardController {

    /** What a native image cannot find by itself: SpEL method calls and the query files. */
    static class TemplateHints implements RuntimeHintsRegistrar {

        @Override
        public void registerHints(RuntimeHints hints, @Nullable ClassLoader classLoader) {
            hints.resources().registerPattern("graphql/*.graphql");
            for (Class<?> type :
                    new Class<?>[] {
                        Item.class,
                        Item.Label.class,
                        Detail.class,
                        Detail.Check.class,
                        Detail.Comment.class,
                        Watcher.RepoState.class
                    }) {
                hints.reflection().registerType(type, MemberCategory.INVOKE_DECLARED_METHODS);
            }
        }
    }

    private final Watcher watcher;
    private final GitHubClient github;

    public DashboardController(Watcher watcher, GitHubClient github) {
        this.watcher = watcher;
        this.github = github;
    }

    /** Comment bodies are foreign HTML: no script may run except our own file. */
    @ModelAttribute
    void securityHeaders(HttpServletResponse response) {
        response.setHeader(
                "Content-Security-Policy",
                "default-src 'self'; img-src 'self' https: data:; style-src 'self' 'unsafe-inline';"
                        + " base-uri 'none'; form-action 'self'; frame-ancestors 'none'");
    }

    @GetMapping("/")
    public String index(Model model) {
        fill(model);
        return "index";
    }

    @GetMapping("/board")
    public String board(Model model) {
        fill(model);
        return "index :: board";
    }

    @PostMapping("/refresh")
    public String refresh() {
        watcher.refresh();
        return "redirect:/";
    }

    @GetMapping("/item/{owner}/{name}/{number}")
    public String item(
            @PathVariable String owner,
            @PathVariable String name,
            @PathVariable int number,
            Model model) {
        Item item =
                watcher.find(owner + "/" + name, number)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("item", item);
        model.addAttribute("detail", github.detail(item.repo(), number));
        return "detail";
    }

    private void fill(Model model) {
        model.addAttribute("items", watcher.items());
        model.addAttribute("repos", watcher.repos());
        model.addAttribute("multiRepo", watcher.repos().size() > 1);
        model.addAttribute("states", watcher.states());
        model.addAttribute("refreshedAt", watcher.refreshedAt());
    }
}
