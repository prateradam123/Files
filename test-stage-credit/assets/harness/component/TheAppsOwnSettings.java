// test-credit harness v2
package com.example.app.component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.PropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.UrlResource;

/**
 * Makes the component run use the app's own settings file, src/main/resources/application.yml (or
 * .yaml/.properties), even when the app has a test copy with the same name in src/test/resources.
 *
 * <p>Spring Boot reads only the first application.yml on the classpath, and test resources come first, so a
 * test copy hides the real one completely: the component run would use the team's test settings and lose
 * every production setting that file leaves out, such as timeouts and size limits. When that happens,
 * this puts the real file back in the test copy's place, for the component run only; the team's own tests
 * still read their copy. With no test copy it does nothing.
 *
 * <p>What the component run changes is listed in one place, on ComponentTestConfiguration, and the
 * addresses of the stand-ins come from Dependencies. Both win over anything in the file.
 *
 * <p>Nothing to adapt. Sections of the file that apply only to a profile are left out, as Spring Boot would
 * leave them out with no profile active.
 */
public final class TheAppsOwnSettings implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final List<String> FILES = List.of("application.yml", "application.yaml", "application.properties");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        for (String file : FILES) {
            URL real = realFileHiddenByATestCopy(file);
            if (real == null) {
                continue;
            }
            String testCopy = sources.stream().map(PropertySource::getName)
                    .filter(name -> name.contains("[" + file + "]")).findFirst().orElse(null);
            List<PropertySource<?>> loaded = load(file, real);
            if (testCopy == null) {
                loaded.forEach(sources::addLast);
                continue;
            }
            for (int i = loaded.size() - 1; i >= 0; i--) {
                sources.addAfter(testCopy, loaded.get(i));
            }
            sources.remove(testCopy);
        }
    }

    /** The main copy of the file, if a copy in the test output hides it; otherwise null. */
    private static URL realFileHiddenByATestCopy(String file) {
        try {
            List<URL> copies = new ArrayList<>();
            for (URL url : Collections.list(TheAppsOwnSettings.class.getClassLoader().getResources(file))) {
                if ("file".equals(url.getProtocol())) {
                    copies.add(url);   // folders of this module; a library's own file inside a jar is not the app's
                }
            }
            boolean hidden = copies.stream().anyMatch(TheAppsOwnSettings::isTestOutput);
            return hidden ? copies.stream().filter(url -> !isTestOutput(url)).findFirst().orElse(null) : null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isTestOutput(URL url) {
        String path = url.getPath();
        return path.contains("/test-classes/") || path.contains("/resources/test/") || path.contains("/classes/java/test/");
    }

    private static List<PropertySource<?>> load(String file, URL url) {
        PropertySourceLoader loader = file.endsWith(".properties") ? new PropertiesPropertySourceLoader()
                : new YamlPropertySourceLoader();
        try {
            List<PropertySource<?>> kept = new ArrayList<>();
            for (PropertySource<?> document : loader.load("The app's own " + file + " (" + url + ")", new UrlResource(url))) {
                if (document.getProperty("spring.config.activate.on-profile") == null
                        && document.getProperty("spring.profiles") == null) {
                    kept.add(document);
                }
            }
            return kept;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
