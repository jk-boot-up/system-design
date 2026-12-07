package com.jkbootup.crawler.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UrlGuardTest {
    @Test
    void refusesAddressesInsideTheNetwork() {
        var guard = new UrlGuard(false);
        for (String url : new String[] {"http://127.0.0.1/", "http://localhost/", "http://10.1.2.3/", "http://192.168.0.5:8080/", "http://172.16.0.1/",
                "http://169.254.169.254/latest/meta-data/", "http://[::1]/", "http://0.0.0.0/", "http://[fd00::1]/", "http://224.0.0.1/"}) {
            assertThat(guard.isAllowed(url)).as(url).isFalse();
        }
        assertThat(guard.isAllowed("http://this-host-does-not-exist.invalid/")).isFalse();      // unresolvable: refuse
        assertThat(guard.isAllowed("http://8.8.8.8/")).isTrue();                                 // a literal public address needs no DNS
        assertThat(new UrlGuard(true).isAllowed("http://127.0.0.1/")).isTrue();
    }
}
