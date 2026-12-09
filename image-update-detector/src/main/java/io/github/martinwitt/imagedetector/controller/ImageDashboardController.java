package io.github.martinwitt.imagedetector.controller;

import io.github.martinwitt.imagedetector.service.HelmChartScanService;
import io.github.martinwitt.imagedetector.service.HelmVersionCheckService;
import io.github.martinwitt.imagedetector.service.UpdatePullRequestService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/")
public class ImageDashboardController {
    private final HelmChartScanService scanService;
    private final HelmVersionCheckService versionCheckService;
    private final UpdatePullRequestService prService;

    public ImageDashboardController(
            HelmChartScanService scanService,
            HelmVersionCheckService versionCheckService,
            UpdatePullRequestService prService) {
        this.scanService = scanService;
        this.versionCheckService = versionCheckService;
        this.prService = prService;
    }

    @PostMapping("/pr")
    public String createPr(
            @RequestParam String app,
            @RequestParam String name,
            @RequestParam String version,
            @RequestParam String latestVersion,
            RedirectAttributes redirect) {
        try {
            redirect.addFlashAttribute(
                    "prUrl", prService.createPr(app, name, version, latestVersion));
        } catch (Exception e) {
            redirect.addFlashAttribute("prError", "PR failed: " + e.getMessage());
        }
        return "redirect:/";
    }

    @GetMapping
    // synchronized: one live scan at a time, parallel page loads would repeat the downloads
    public synchronized String index(Model model) {
        scanService.scanHelmCharts();
        versionCheckService.checkForUpdates();
        Map<String, List<HelmChartScanService.ChartDependency>> scannedApps =
                scanService.getScannedCharts();
        Map<String, HelmVersionCheckService.ChartInfo> trackedCharts =
                versionCheckService.getTrackedCharts();

        List<Map<String, Object>> allDependencies = new ArrayList<>();
        int outOfDateCount = 0;

        for (Map.Entry<String, List<HelmChartScanService.ChartDependency>> entry :
                scannedApps.entrySet()) {
            String appName = entry.getKey();
            for (HelmChartScanService.ChartDependency dep : entry.getValue()) {
                Map<String, Object> depMap = new LinkedHashMap<>();
                depMap.put("app", appName);
                depMap.put("name", dep.name());
                depMap.put("version", dep.version());
                depMap.put("repository", dep.repository());

                HelmVersionCheckService.ChartInfo chartInfo =
                        trackedCharts.get(appName + "/" + dep.name());
                if (chartInfo != null && chartInfo.latestVersion() != null) {
                    depMap.put("latestVersion", chartInfo.latestVersion());
                    if (!chartInfo.latestVersion().equals(dep.version())) {
                        outOfDateCount++;
                    }
                }

                allDependencies.add(depMap);
            }
        }

        model.addAttribute("dependencies", allDependencies);
        model.addAttribute("dependencyCount", allDependencies.size());
        model.addAttribute("appCount", scannedApps.size());
        model.addAttribute("outOfDateCount", outOfDateCount);

        return "index";
    }
}
