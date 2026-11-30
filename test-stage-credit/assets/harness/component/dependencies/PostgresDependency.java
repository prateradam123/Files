// test-credit harness v2
package com.example.app.component.dependencies;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * A real PostgreSQL, started inside the test's own JVM from the binaries in the
 * io.zonky.test:embedded-postgres library. No Docker, and no imitation: the app's Flyway or Liquibase
 * migrations run on it as in production, and the app's own spring.jpa.hibernate.ddl-auto is kept. Steps
 * normally read and write through the app's own repositories; jdbc() is for the rare table that has none.
 *
 * <p>Which database class to use: this one for an app whose production database is PostgreSQL;
 * SqlDatabaseDependency (H2) only for an app whose database is not PostgreSQL, where no real engine runs
 * without Docker.
 *
 * <p>Which PostgreSQL: the major version comes from the io.zonky.test.postgres:embedded-postgres-binaries-bom
 * version pinned in the app's build (16.9.0 in the build examples, so PostgreSQL 16). To change it, change
 * that one version to another from the same line, such as 15.14.0, and match the major version of the
 * app's production database (for example the RDS engine version). The library itself does not decide it.
 *
 * <p>Each run starts its own server in its own temporary data directory on a free port, and removes both when
 * the JVM ends, so two builds on one machine never clash. It listens on localhost only.
 *
 * <p>It replaces the app's Spring Boot datasource url, user and password. An app that gives Flyway or
 * Liquibase a url or user of their own (spring.flyway.url, spring.liquibase.url) has to have those two
 * properties pointed here as well: add them in pointTheAppAtIt. An app that builds its own
 * DataSource bean, has several datasources or uses R2DBC needs a hand-written class instead: reset() would
 * otherwise empty a database nobody is using. An app that works in a schema other than public says so with
 * inSchema(...), and the app's own settings must point its connections at that schema.
 *
 * <p>ADAPT (optional): list reference tables whose rows the scenarios rely on (seed or lookup data loaded by
 * a migration) as constructor arguments, and reset() leaves them alone. A reference table that has a foreign
 * key to a table that is emptied is emptied with it (CASCADE); keep only tables that others point at.
 */
public final class PostgresDependency implements Dependency {

    /** Tables that hold schema history, not test data. Compared in lower case; a trailing * matches a prefix. */
    private static final Set<String> KEEP = Set.of("flyway_schema_history", "databasechangeloglock");
    private static final String KEEP_PREFIX = "databasechangelog";

    private final EmbeddedPostgres postgres;
    private final Path dataDirectory;
    private final Set<String> keep = new HashSet<>(KEEP);
    private final JdbcTemplate jdbc;
    private String schema = "public";
    private ConfigurableListableBeanFactory beans;

    /** @param referenceTables tables to leave as they are on reset, because they hold seed or lookup rows */
    public PostgresDependency(String... referenceTables) {
        for (String table : referenceTables) {
            keep.add(table.toLowerCase(Locale.ROOT));
        }
        try {
            dataDirectory = Files.createTempDirectory("component-postgres-");
            postgres = EmbeddedPostgres.builder()
                    .setDataDirectory(dataDirectory)
                    .setCleanDataDirectory(true)
                    .setPort(0)   // a free port chosen by the operating system, so nothing clashes
                    // A throw-away database: never worth waiting for the disk.
                    .setServerConfig("fsync", "off")
                    .setServerConfig("synchronous_commit", "off")
                    .setServerConfig("full_page_writes", "off")
                    .start();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not start the embedded PostgreSQL", e);
        }
        LoggerFactory.getLogger(PostgresDependency.class).info("Component-test PostgreSQL listening on port {}, data in {}", postgres.getPort(), dataDirectory);
        Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "component-postgres-stop"));
        jdbc = new JdbcTemplate(postgres.getPostgresDatabase());
    }

    /** The schema the app's tables are in, when it is not public. Call it right after the constructor. */
    public PostgresDependency inSchema(String schema) {
        this.schema = schema;
        return this;
    }

    /** Plain JDBC access to the same database the app is using. */
    public JdbcTemplate jdbc() {
        return jdbc;
    }

    // ---- for the harness ----

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    /** Remembers the app's beans, so reset() can clear any Spring caches too. */
    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        this.beans = beans;
    }

    /**
     * One TRUNCATE ... RESTART IDENTITY CASCADE over every table in the app's schema except the migration
     * history and the reference tables, then clears the caches of any Spring CacheManager (ids are reused, so
     * a cached lookup would return the previous scenario's object).
     */
    @Override
    public void reset() {
        List<String> tables = userTables();
        if (!tables.isEmpty()) {
            jdbc.execute("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE");
        }
        Dependency.clearSpringCaches(beans);
    }

    /** Every table of the app, and a few of its rows, for the failure report. */
    @Override
    public String describe() {
        StringBuilder text = new StringBuilder("database (PostgreSQL) rows, up to 20 per table:");
        try {
            for (String table : userTables()) {
                Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
                text.append("\n  ").append(table).append(": ").append(count).append(" rows");
                for (String row : jdbc.queryForList("SELECT row_to_json(t)::text FROM " + table + " t LIMIT 20", String.class)) {
                    text.append("\n    ").append(row);
                }
            }
        } catch (RuntimeException e) {
            text.append("\n  (could not read: ").append(e.getMessage()).append(")");
        }
        return text.toString();
    }

    private List<String> userTables() {
        return jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = ? ORDER BY tablename", String.class, schema)
                .stream()
                .filter(table -> !keep.contains(table.toLowerCase(Locale.ROOT)) && !table.toLowerCase(Locale.ROOT).startsWith(KEEP_PREFIX))
                .map(table -> "\"" + schema + "\".\"" + table + "\"")
                .collect(Collectors.toList());
    }

    private void stop() {
        try {
            postgres.close();
        } catch (IOException | RuntimeException ignored) {
            // the JVM is ending; the data directory is removed by the library or by the operating system's tmp cleaning
        }
    }
}
