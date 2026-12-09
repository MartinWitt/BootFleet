package io.github.martinwitt.repowatch;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(RepoWatchProperties.class)
public class RepoWatchApplication {

    public static void main(String[] args) {
        SpringApplication.run(RepoWatchApplication.class, args);
    }

    /**
     * Load data before reporting ready, so a Knative cold start does not serve an empty dashboard.
     */
    @Bean
    ApplicationRunner initialRefresh(Watcher watcher) {
        return args -> watcher.refresh();
    }
}
