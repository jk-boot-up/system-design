package com.jkbootup.ids;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Two whole nodes over HTTP on one database, which is then taken away. */
@Tag("containers")
@Timeout(180)
class ServiceIT {
    static final String KEY = "operator";
    final HttpClient http = HttpClient.newHttpClient();

    static ConfigurableApplicationContext node(PostgreSQLContainer db) {
        return new SpringApplicationBuilder(IdServiceApplication.class).run(
                "--server.port=0", "--spring.datasource.url=" + db.getJdbcUrl() + "&connectTimeout=1&socketTimeout=1",
                "--spring.datasource.username=" + db.getUsername(), "--spring.datasource.password=" + db.getPassword(),
                "--spring.datasource.hikari.connection-timeout=500", "--ids.lease=6s", "--ids.renew-every=1s", "--ids.operator-key=" + KEY,
                "--ids.code-keys=A=a secret of the test with 32 bytes or more", "--ids.lab=true", "--logging.structured.format.console=");
    }

    HttpResponse<String> call(ConfigurableApplicationContext node, String method, String path, String body) throws Exception {
        String port = node.getBean(Environment.class).getProperty("local.server.port");
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10)).header("X-Operator-Key", KEY)
                .header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    static Set<String> ids(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        Set<String> out = new HashSet<>();
        Matcher m = Pattern.compile("\"([0-9a-f-]+)\"").matcher(r.body().substring(r.body().indexOf('[')));
        while (m.find()) out.add(m.group(1));
        return out;
    }

    @Test
    void twoNodesGoOnThroughAnOutageUntilTheReservedTimeEndsAndRecoverByThemselves() throws Exception {
        try (PostgreSQLContainer db = new PostgreSQLContainer("postgres:18.7-alpine")) {
            db.start();
            try (var a = node(db); var b = node(db)) {
                Set<String> all = new HashSet<>();
                for (int i = 0; i < 20; i++) {
                    all.addAll(ids(call(a, "POST", "/v1/ids/snowflake?count=500", "")));
                    all.addAll(ids(call(b, "POST", "/v1/ids/snowflake?count=500", "")));
                }
                assertThat(all).hasSize(20_000);

                assertThat(call(a, "PUT", "/v1/series/invoices", "{\"startAt\":1000}").statusCode()).isEqualTo(201);
                assertThat(call(b, "PUT", "/v1/series/invoices", "{\"startAt\":1}").statusCode()).isEqualTo(200);
                assertThat(ids(call(a, "POST", "/v1/series/invoices/numbers", ""))).containsExactly("1000");
                assertThat(ids(call(b, "POST", "/v1/series/invoices/numbers", ""))).containsExactly("2000");

                String id = ids(call(a, "POST", "/v1/ids/snowflake", "")).iterator().next();
                String code = call(a, "GET", "/v1/ids/" + id + "/public-code", "").body().replaceAll(".*\"code\":\"(\\w+)\".*", "$1");
                assertThat(call(b, "GET", "/v1/public-codes/" + code, "").body()).contains(id);

                assertThat(call(a, "POST", "/v1/lab/clock?offsetMs=-3000", "").statusCode()).isEqualTo(200);
                assertThat(call(a, "POST", "/v1/ids/snowflake", "").body()).contains("clock-behind");
                call(a, "POST", "/v1/lab/clock?offsetMs=0", "");
                ids(call(a, "POST", "/v1/ids/snowflake", ""));

                db.getDockerClient().pauseContainerCmd(db.getContainerId()).exec();
                try {
                    ids(call(a, "POST", "/v1/ids/snowflake?count=10", ""));
                    ids(call(a, "POST", "/v1/series/invoices/numbers?count=900", ""));
                    HttpResponse<String> refused = waitFor(a, 503, 15_000);
                    assertThat(refused.body()).contains("window-ended");
                    assertThat(refused.headers().firstValue("Retry-After")).contains("1");
                    assertThat(ids(call(a, "POST", "/v1/ids/uuid7?count=10", ""))).hasSize(10);
                    assertThat(call(a, "GET", "/actuator/health/readiness", "").statusCode()).isEqualTo(200);
                } finally {
                    db.getDockerClient().unpauseContainerCmd(db.getContainerId()).exec();
                }
                waitFor(a, 200, 15_000);
                assertThat(call(a, "GET", "/actuator/prometheus", "").body())
                        .contains("ids_refused_total{reason=\"window-ended\"}").contains("ids_lease_steps_total{outcome=\"store_unreachable\"}");
            }
        }
    }

    HttpResponse<String> waitFor(ConfigurableApplicationContext node, int status, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (true) {
            HttpResponse<String> r = call(node, "POST", "/v1/ids/snowflake", "");
            if (r.statusCode() == status) return r;
            assertThat(System.currentTimeMillis()).as("no answer %s, last: %s", status, r.body()).isLessThan(end);
            Thread.sleep(200);
        }
    }
}
