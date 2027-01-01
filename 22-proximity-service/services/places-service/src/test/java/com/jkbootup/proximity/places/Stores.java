package com.jkbootup.proximity.places;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** PostGIS and Redis, started once for all tests that need them. */
final class Stores {
    static final DockerImageName POSTGIS = DockerImageName.parse("imresamu/postgis:18-3.6.1-alpine3.23").asCompatibleSubstituteFor("postgres");
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGIS);
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.4.8-alpine").withExposedPorts(6379);

    static { POSTGRES.start(); REDIS.start(); }

    private Stores() {}

    static void register(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("places.token-secret", () -> "0123456789abcdef0123456789abcdef");
        r.add("places.dev-tokens", () -> "true");
        r.add("logging.structured.format.console", () -> "");
    }

    /** A frozen container is worse than a stopped one: connections stay open and nobody answers. */
    static void whileFrozen(GenericContainer<?> c, Checked what) throws Exception {
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(c.getContainerId()).exec();
        try { what.run(); } finally { docker.unpauseContainerCmd(c.getContainerId()).exec(); }
    }

    interface Checked { void run() throws Exception; }
}
