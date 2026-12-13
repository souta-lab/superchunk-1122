package dev.superchunk.lithium.upstream.common.services;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Iterator;
import java.util.ServiceLoader;

public class Services {
    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Services");

    // This code is used to load a service for the current environment. Your implementation of the service must be defined
    // manually by including a text file in META-INF/services named with the fully qualified class name of the service.
    // Inside the file you should write the fully qualified class name of the implementation to load for the platform.
    public static <T> T load(Class<T> clazz) {
        Iterator<T> services = ServiceLoader.load(clazz).iterator();
        if (!services.hasNext()) {
            throw new NullPointerException("Failed to load service for " + clazz.getName());
        }
        T loadedService = services.next();
        LOGGER.debug("Loaded {} for service {}", loadedService, clazz);
        return loadedService;
    }
}
