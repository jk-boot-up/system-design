package com.jkbootup.maps.app.traffic;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Store;
import com.jkbootup.maps.app.shared.Worker;
import com.jkbootup.maps.core.sim.TrueTraffic;
import com.jkbootup.maps.core.traffic.SpeedProfile;
import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/**
 * Creates the tables, then the usual speeds of every hour of the week. In a real city the speeds come from weeks of observations; a computer that has
 * been running for a minute has none, so they are taken from the simulated world, without its moods and jams. This is the only place where the
 * system learns anything from the simulation other than through positions.
 */
@Component
@ConditionalOnProperty(name = "maps.role", havingValue = "traffic")
class ProfileJob extends Worker {
    private final MapsProperties properties;
    private final MapWorld world;
    private final Store store;
    private final DataSource dataSource;
    private volatile boolean done;

    ProfileJob(MapsProperties properties, MapWorld world, Store store, DataSource dataSource) {
        this.properties = properties;
        this.world = world;
        this.store = store;
        this.dataSource = dataSource;
    }

    @Override protected void work() throws Exception {
        if (!done) {
            Flyway.configure().dataSource(dataSource).load().migrate();
            String edition = world.city().edition();
            if (!store.hasProfile(edition)) {
                SpeedProfile p = new TrueTraffic(world.city(), properties.citySeed() + 1).longTermProfile();
                for (int s = 0; s < SpeedProfile.SLOTS; s++) store.saveProfileRow(edition, s, p.row(s));     // stopped half way, it simply runs again
                log.info("usual speeds of {} stored", edition);
            }
            done = true;
        }
        while (isRunning()) Thread.sleep(400);
    }
}
