// test-credit harness v2
package com.example.app.component.dependencies;

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.DynamicPropertyRegistry;

/** What every dependency does for the harness. Each one adds its own real tool and helpers on top. */
public interface Dependency {

    /** Tell the app where this is, in place of the real thing's address. */
    default void pointTheAppAtIt(DynamicPropertyRegistry registry) {
    }

    /** Take the place of the beans the app would otherwise build for the real thing. */
    default void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
    }

    /** Back to empty. Runs before each scenario. */
    void reset();

    /** Fail the scenario if something happened that it did not allow for. Runs after each scenario. */
    default void check() {
    }

    /**
     * What this dependency saw during the scenario, as plain text, for the failure report: the calls an API
     * received, the rows a database holds. The harness attaches it to a scenario that failed. Empty means
     * there is nothing worth showing.
     */
    default String describe() {
        return "";
    }

    /** Gives the app this object for every bean of the type it defines. The real ones are never built. */
    static <T> void replaceBeansOfType(ConfigurableListableBeanFactory beans, Class<T> type, T replacement) {
        String[] names = beans.getBeanNamesForType(type, true, false);
        if (names.length == 0) {
            throw new IllegalStateException("The app defines no bean of type " + type.getSimpleName()
                    + ", so there is nothing to replace. If the app builds one inside a class, make it a bean."
                    + " If the app does not use one, take it out of Dependencies.");
        }
        for (String name : names) {
            ((AbstractBeanDefinition) beans.getBeanDefinition(name)).setInstanceSupplier(() -> replacement);
        }
    }

    /**
     * Empties every Spring cache the app has. A database reset reuses ids, so a cached lookup would return
     * the previous scenario's object. Does nothing if the app has no CacheManager.
     */
    static void clearSpringCaches(ConfigurableListableBeanFactory beans) {
        if (beans == null) {
            return;
        }
        for (CacheManager manager : beans.getBeansOfType(CacheManager.class).values()) {
            for (String name : manager.getCacheNames()) {
                Cache cache = manager.getCache(name);
                if (cache != null) {
                    cache.clear();
                }
            }
        }
    }
}
