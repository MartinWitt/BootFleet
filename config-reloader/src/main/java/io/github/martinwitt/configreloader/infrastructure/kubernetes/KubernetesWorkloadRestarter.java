package io.github.martinwitt.configreloader.infrastructure.kubernetes;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.martinwitt.configreloader.ConfigReloaderProperties;
import io.github.martinwitt.configreloader.domain.model.WorkloadId;
import io.github.martinwitt.configreloader.domain.port.WorkloadRestarter;
import io.micrometer.core.annotation.Timed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Kubernetes adapter for restarting workloads. Does a rollout restart (like {@code kubectl rollout
 * restart}), so the controller replaces pods one by one instead of all at once.
 */
@Component
public class KubernetesWorkloadRestarter implements WorkloadRestarter {
    private static final Logger logger = LoggerFactory.getLogger(KubernetesWorkloadRestarter.class);

    private final KubernetesClient kubernetesClient;
    private final ConfigReloaderProperties properties;

    public KubernetesWorkloadRestarter(
            KubernetesClient kubernetesClient, ConfigReloaderProperties properties) {
        this.kubernetesClient = kubernetesClient;
        this.properties = properties;
    }

    @Override
    @Timed(value = "workload.restart.duration", description = "Time taken to restart workload pods")
    public void restartWorkload(WorkloadId workloadId) {
        if (properties.isDryRun()) {
            logger.info("[DRY RUN] Would rollout restart workload {}", workloadId);
            return;
        }
        try {
            String namespace = workloadId.namespace();
            String name = workloadId.name();
            switch (workloadId.type()) {
                case DEPLOYMENT ->
                        kubernetesClient
                                .apps()
                                .deployments()
                                .inNamespace(namespace)
                                .withName(name)
                                .rolling()
                                .restart();
                case STATEFULSET ->
                        kubernetesClient
                                .apps()
                                .statefulSets()
                                .inNamespace(namespace)
                                .withName(name)
                                .rolling()
                                .restart();
            }
            logger.info("Rollout restarted workload {}", workloadId);
        } catch (Exception e) {
            logger.error("Failed to restart workload {}", workloadId, e);
            throw new WorkloadRestartException("Failed to restart workload: " + workloadId, e);
        }
    }

    public static class WorkloadRestartException extends RuntimeException {
        public WorkloadRestartException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
