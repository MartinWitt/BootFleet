package io.github.martinwitt.configreloader.infrastructure.kubernetes.informer.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.github.martinwitt.configreloader.application.service.ConfigResourceUpdateService;
import io.github.martinwitt.configreloader.domain.model.ConfigResourceId;
import io.github.martinwitt.configreloader.domain.model.ConfigResourceType;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Metadata-only updates must not restart workloads; content changes must. */
class EventHandlerUpdateFilterTest {

    private final ConfigResourceUpdateService updateService =
            mock(ConfigResourceUpdateService.class);

    @Test
    void secretMetadataOnlyUpdateIsIgnored() {
        new SecretEventHandler(updateService)
                .onUpdate(secret("1", Map.of(), "pw"), secret("2", Map.of("argocd", "x"), "pw"));

        verify(updateService, never()).handleConfigResourceUpdate(any());
    }

    @Test
    void secretDataChangeTriggersUpdate() {
        new SecretEventHandler(updateService)
                .onUpdate(secret("1", Map.of(), "pw"), secret("2", Map.of(), "new-pw"));

        verify(updateService)
                .handleConfigResourceUpdate(
                        new ConfigResourceId("ns", "s", ConfigResourceType.SECRET));
    }

    @Test
    void configMapMetadataOnlyUpdateIsIgnored() {
        new ConfigMapEventHandler(updateService)
                .onUpdate(configMap("1", Map.of(), "a"), configMap("2", Map.of("x", "y"), "a"));

        verify(updateService, never()).handleConfigResourceUpdate(any());
    }

    @Test
    void configMapDataChangeTriggersUpdate() {
        new ConfigMapEventHandler(updateService)
                .onUpdate(configMap("1", Map.of(), "a"), configMap("2", Map.of(), "b"));

        verify(updateService)
                .handleConfigResourceUpdate(
                        new ConfigResourceId("ns", "cm", ConfigResourceType.CONFIGMAP));
    }

    private static Secret secret(String resourceVersion, Map<String, String> labels, String value) {
        return new SecretBuilder()
                .withNewMetadata()
                .withNamespace("ns")
                .withName("s")
                .withResourceVersion(resourceVersion)
                .withLabels(labels)
                .endMetadata()
                .withData(Map.of("password", value))
                .build();
    }

    private static ConfigMap configMap(
            String resourceVersion, Map<String, String> labels, String value) {
        return new ConfigMapBuilder()
                .withNewMetadata()
                .withNamespace("ns")
                .withName("cm")
                .withResourceVersion(resourceVersion)
                .withLabels(labels)
                .endMetadata()
                .withData(Map.of("key", value))
                .build();
    }
}
