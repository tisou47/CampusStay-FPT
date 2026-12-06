package vn.fpt.campusstay;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.Flyway;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * PostgreSQL 17 for integration tests (needs Docker). One container per test JVM. For each set of Flyway locations a
 * context asks for ({@code spring.flyway.locations}: the test seed, or the dev base data) a template database is
 * migrated and seeded once; every Spring context then gets a fresh copy of it ({@code CREATE DATABASE … TEMPLATE}),
 * dropped when the context closes. Each context still runs Flyway, which only validates its copy.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestcontainer {

    // Durability is not needed for a throwaway test database; one server holds the pools of several contexts.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withCommand("postgres", "-c", "fsync=off", "-c", "synchronous_commit=off", "-c", "full_page_writes=off",
                    "-c", "max_connections=300");
    private static final Map<String, String> TEMPLATES = new HashMap<>();
    private static final AtomicInteger NAMES = new AtomicInteger();

    @Bean(destroyMethod = "drop")
    DatabaseCopy postgresDatabase(Environment env) {
        String template = template(env.getProperty("spring.flyway.locations", "classpath:db/migration"));
        String name = "ctx_" + NAMES.incrementAndGet();
        admin("CREATE DATABASE " + name + " TEMPLATE " + template);
        return new DatabaseCopy(name);
    }

    private static synchronized String template(String locations) {
        String template = TEMPLATES.get(locations);
        if (template == null) {
            if (!POSTGRES.isRunning()) {
                POSTGRES.start();
            }
            template = "template_" + NAMES.incrementAndGet();
            admin("CREATE DATABASE " + template);
            Flyway.configure().dataSource(url(template), POSTGRES.getUsername(), POSTGRES.getPassword())
                    .locations(locations.split("\\s*,\\s*")).load().migrate();
            TEMPLATES.put(locations, template);
        }
        return template;
    }

    private static String url(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
                + "/" + database;
    }

    private static void admin(String sql) {
        try (Connection c = DriverManager.getConnection(url("postgres"), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Test database: " + sql, e);
        }
    }

    /** One context's own database. */
    record DatabaseCopy(String name) implements JdbcConnectionDetails {

        @Override
        public String getJdbcUrl() {
            return url(name);
        }

        @Override
        public String getUsername() {
            return POSTGRES.getUsername();
        }

        @Override
        public String getPassword() {
            return POSTGRES.getPassword();
        }

        /** Runs after the context's connection pool closed (the pool depends on this bean). */
        void drop() {
            admin("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
        }
    }
}
