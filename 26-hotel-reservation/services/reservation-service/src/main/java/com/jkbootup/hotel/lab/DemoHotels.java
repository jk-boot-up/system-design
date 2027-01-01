package com.jkbootup.hotel.lab;

import com.jkbootup.hotel.HotelProperties;
import com.jkbootup.hotel.store.Catalogue;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Invented hotels in real time zones, so that there is something to search on an empty database. */
@Component
@ConditionalOnProperty(name = "hotel.dev-mode", havingValue = "true")
class DemoHotels implements ApplicationRunner {
    private record Town(String name, String zone, String currency) {}

    private static final List<Town> TOWNS = List.of(new Town("Port Alder", "America/New_York", "USD"), new Town("Lindenau", "Europe/Berlin", "EUR"), new Town("Saffron Bay", "Asia/Kolkata", "INR"), new Town("Kitamori", "Asia/Tokyo", "JPY"));
    private static final List<String> HOUSES = List.of("Heron", "Lantern", "Old Mill", "Compass", "Juniper", "Northlight", "Copper Kettle", "Willow", "Observatory", "Tideway");

    private final Catalogue catalogue;
    private final HotelProperties props;
    private final JdbcClient db;
    private final TransactionTemplate tx;

    DemoHotels(Catalogue catalogue, HotelProperties props, JdbcClient db, TransactionTemplate tx) { this.catalogue = catalogue; this.props = props; this.db = db; this.tx = tx; }

    @Override public void run(ApplicationArguments args) {
        tx.executeWithoutResult(s -> {
            // Two nodes start together and one of them fills the tables. The other does not wait: on a busy computer the wait could outlast the socket timeout.
            if (!db.sql("SELECT pg_try_advisory_xact_lock(26002)").query(Boolean.class).single()) return;
            if (db.sql("SELECT count(*) FROM hotels").query(Integer.class).single() > 0) return;
            for (Town t : TOWNS) for (int i = 0; i < HOUSES.size(); i++) {
                var h = catalogue.createHotel(HOUSES.get(i) + " " + t.name, t.name, ZoneId.of(t.zone), t.currency);
                catalogue.createRoomType(h, "Double", 2, 40, 5, 11_000 + i * 900L, 20, props.horizonDays());
                catalogue.createRoomType(h, "Family", 4, 12, 0, 17_000 + i * 1_100L, 25, props.horizonDays());
                catalogue.createRoomType(h, "Suite", 2, 3, 0, 32_000 + i * 2_300L, 30, props.horizonDays());
            }
            LoggerFactory.getLogger(DemoHotels.class).info("created {} invented hotels", TOWNS.size() * HOUSES.size());
        });
    }
}
