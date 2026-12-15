package io.github.martinwitt.configreloader.infrastructure.kubernetes.informer.handler;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.client.informers.ResourceEventHandler;
import io.github.martinwitt.configreloader.application.service.ConfigResourceUpdateService;
import io.github.martinwitt.configreloader.domain.model.ConfigResourceId;
import io.github.martinwitt.configreloader.domain.model.ConfigResourceType;
import io.micrometer.core.annotation.Counted;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ConfigMapEventHandler implements ResourceEventHandler<ConfigMap> {
    private static final Logger logger = LoggerFactory.getLogger(ConfigMapEventHandler.class);

    private final ConfigResourceUpdateService configResourceUpdateService;

    public ConfigMapEventHandler(ConfigResourceUpdateService configResourceUpdateService) {
        this.configResourceUpdateService = configResourceUpdateService;
    }

    @Override
    public void onAdd(ConfigMap configMap) {
        logger.trace(
                "ConfigMap added: {}/{}",
                configMap.getMetadata().getNamespace(),
                configMap.getMetadata().getName());
    }

    @Override
    @Counted(value = "informer.configmap.update", description = "Count of configmap update events")
    public void onUpdate(ConfigMap oldConfigMap, ConfigMap newConfigMap) {
        String namespace = newConfigMap.getMetadata().getNamespace();
        String name = newConfigMap.getMetadata().getName();

        // Metadata-only updates (labels, annotations, owner refs, resync) bump resourceVersion too;
        // only a content change should restart workloads.
        if (oldConfigMap != null
                && Objects.equals(oldConfigMap.getData(), newConfigMap.getData())
                && Objects.equals(oldConfigMap.getBinaryData(), newConfigMap.getBinaryData())) {
            logger.trace("ConfigMap {}/{} updated but data unchanged", namespace, name);
            return;
        }

        logger.info("ConfigMap {}/{} was updated", namespace, name);

        ConfigResourceId resourceId =
                new ConfigResourceId(namespace, name, ConfigResourceType.CONFIGMAP);

        configResourceUpdateService.handleConfigResourceUpdate(resourceId);
    }

    @Override
    public void onDelete(ConfigMap configMap, boolean deletedFinalStateUnknown) {
        logger.debug(
                "ConfigMap deleted: {}/{}",
                configMap.getMetadata().getNamespace(),
                configMap.getMetadata().getName());
    }
}
