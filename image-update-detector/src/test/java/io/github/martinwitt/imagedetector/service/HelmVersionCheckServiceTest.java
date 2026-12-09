package io.github.martinwitt.imagedetector.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HelmVersionCheckServiceTest {

    @Test
    void rescanKeepsLatestVersionUntilCurrentVersionChanges() {
        var service = new HelmVersionCheckService();
        service.registerChart("app", "chart", "1.0.0", "https://repo");
        service.getTrackedCharts().get("app/chart").updateLatestVersion("2.0.0");

        service.registerChart("app", "chart", "1.0.0", "https://repo");
        assertThat(service.getTrackedCharts().get("app/chart").latestVersion()).isEqualTo("2.0.0");

        service.registerChart("app", "chart", "1.5.0", "https://repo");
        assertThat(service.getTrackedCharts().get("app/chart").latestVersion()).isEqualTo("1.5.0");
    }
}
