// test-credit harness v2
package com.example.app.component.dependencies;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * A relational database, replaced by H2 imitating the real one. Steps normally read and write through the
 * app's own repositories; jdbc() is for the rare table that has none.
 *
 * <p>Which database class to use: for an app whose production database is PostgreSQL, use
 * PostgresDependency (a real PostgreSQL, so the app's migrations and queries run as in production). Use
 * this H2 class only for an app whose database is not PostgreSQL (Oracle, MSSQLServer, MySQL), where no
 * real engine runs without Docker. H2 in a compatibility mode is not the real database: PostgreSQL-only
 * column types, indexes and functions, and its error behaviour, differ.
 *
 * <p>Hibernate builds the schema (create-drop), because migrations written for another database rarely run on
 * H2: also put spring.flyway.enabled=false (or spring.liquibase.enabled=false) in the properties list of
 * ComponentTestConfiguration, and list in the PR that the migrations are not tested. For an app whose
 * production database is H2 itself, keep its migrations on and delete the ddl-auto line below. For a
 * PostgreSQL app whose team asked for H2 anyway, do as they ask and list in the PR what it costs: migrations
 * untested, and any PostgreSQL behaviour the scenarios cannot see.
 *
 * <p>It replaces the app's Spring Boot datasource settings (url, user, driver) and the JPA dialect. An app
 * that builds its own DataSource bean, has several datasources, uses a non-default schema or R2DBC needs a
 * hand-written class instead: reset() would otherwise empty a database nobody is using.
 *
 * <p>ADAPT (optional): list reference tables whose rows the scenarios rely on (seed or lookup data loaded
 * by data.sql or a migration) as extra constructor arguments, and reset() leaves them alone.
 * Works on H2 1.4.200 (Spring Boot 2.4 to 2.6) and on H2 2.x.
 */
public final class SqlDatabaseDependency implements Dependency {

    /** Tables that hold schema history, not test data. */
    private static final Set<String> KEEP =
            Set.of("FLYWAY_SCHEMA_HISTORY", "DATABASECHANGELOG", "DATABASECHANGELOGLOCK");

    private final String url;
    private final Set<String> keep = new HashSet<>(KEEP);
    private JdbcTemplate jdbc;
    private ConfigurableListableBeanFactory beans;

    /**
     * @param mode the database to imitate: PostgreSQL, Oracle, MSSQLServer or MySQL
     * @param referenceTables tables to leave as they are on reset, because they hold seed or lookup rows
     */
    public SqlDatabaseDependency(String mode, String... referenceTables) {
        this.url = "jdbc:h2:mem:component;MODE=" + mode + ";DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE";
        for (String table : referenceTables) {
            keep.add(table.toUpperCase(Locale.ROOT));
        }
    }

    /** Plain JDBC access to the same database the app is using. */
    public JdbcTemplate jdbc() {
        if (jdbc == null) {
            jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        }
        return jdbc;
    }

    // ---- for the harness ----

    /** The number of rows in each table, for the failure report. */
    @Override
    public String describe() {
        StringBuilder text = new StringBuilder("database (H2) rows per table:");
        try {
            for (String table : jdbc().queryForList("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES "
                    + "WHERE TABLE_SCHEMA = SCHEMA() AND TABLE_TYPE IN ('TABLE', 'BASE TABLE') ORDER BY TABLE_NAME", String.class)) {
                text.append("\n  ").append(table).append(": ")
                        .append(jdbc().queryForObject("SELECT COUNT(*) FROM \"" + table + "\"", Long.class));
            }
        } catch (RuntimeException e) {
            text.append("\n  (could not read: ").append(e.getMessage()).append(")");
        }
        return text.toString();
    }

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        // An app that names the real driver or dialect (org.postgresql.Driver, PostgreSQLDialect) would fail to start on H2.
        registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.H2Dialect");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.H2Dialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    /** Remembers the app's beans, so reset() can clear any Spring caches too. */
    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        this.beans = beans;
    }

    /**
     * Empties every table except the reference tables, including ones linked by foreign keys, restarts
     * generated ids, and clears the caches of any Spring CacheManager (ids are reused, so a cached lookup
     * would return the previous scenario's object).
     */
    @Override
    public void reset() {
        jdbc().execute("SET REFERENTIAL_INTEGRITY FALSE");
        try {
            // H2 2.x calls a user table 'BASE TABLE'; H2 1.4.200 calls it 'TABLE'.
            List<String> tables = jdbc().queryForList(
                    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES "
                            + "WHERE TABLE_SCHEMA = SCHEMA() AND TABLE_TYPE IN ('TABLE', 'BASE TABLE')",
                    String.class);
            for (String table : tables) {
                if (!keep.contains(table.toUpperCase(Locale.ROOT))) {
                    jdbc().execute("TRUNCATE TABLE \"" + table + "\" RESTART IDENTITY");
                }
            }
        } finally {
            jdbc().execute("SET REFERENTIAL_INTEGRITY TRUE");
        }
        clearCaches();
    }

    private void clearCaches() {
        Dependency.clearSpringCaches(beans);
    }
}
