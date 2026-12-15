package io.github.martinwitt.configreloader.infrastructure.kubernetes.informer.handler;

import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.informers.ResourceEventHandler;
import io.github.martinwitt.configreloader.application.service.ConfigResourceUpdateService;
import io.github.martinwitt.configreloader.domain.model.ConfigResourceId;
import io.github.martinwitt.configreloader.domain.model.ConfigResourceType;
import io.micrometer.core.annotation.Counted;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SecretEventHandler implements ResourceEventHandler<Secret> {
    private static final Logger logger = LoggerFactory.getLogger(SecretEventHandler.class);

    private final ConfigResourceUpdateService configResourceUpdateService;

    public SecretEventHandler(ConfigResourceUpdateService configResourceUpdateService) {
        this.configResourceUpdateService = configResourceUpdateService;
    }

    @Override
    public void onAdd(Secret secret) {
        logger.trace(
                "Secret added: {}/{}",
                secret.getMetadata().getNamespace(),
                secret.getMetadata().getName());
    }

    @Override
    @Counted(value = "informer.secret.update", description = "Count of secret update events")
    public void onUpdate(Secret oldSecret, Secret newSecret) {
        String namespace = newSecret.getMetadata().getNamespace();
        String name = newSecret.getMetadata().getName();

        // Metadata-only updates (labels, annotations, owner refs, resync) bump resourceVersion too;
        // only a content change should restart workloads.
        if (oldSecret != null
                && Objects.equals(oldSecret.getData(), newSecret.getData())
                && Objects.equals(oldSecret.getStringData(), newSecret.getStringData())) {
            logger.trace("Secret {}/{} updated but data unchanged", namespace, name);
            return;
        }

        logger.info("Secret {}/{} was updated", namespace, name);

        ConfigResourceId resourceId =
                new ConfigResourceId(namespace, name, ConfigResourceType.SECRET);

        configResourceUpdateService.handleConfigResourceUpdate(resourceId);
    }

    @Override
    public void onDelete(Secret secret, boolean deletedFinalStateUnknown) {
        logger.debug(
                "Secret deleted: {}/{}",
                secret.getMetadata().getNamespace(),
                secret.getMetadata().getName());
    }
}
