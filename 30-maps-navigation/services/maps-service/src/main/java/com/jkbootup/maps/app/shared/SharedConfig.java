package com.jkbootup.maps.app.shared;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.CityGenerator;
import com.jkbootup.maps.core.match.SegmentGrid;
import com.jkbootup.maps.core.route.CustomizableHierarchy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@Configuration
@EnableScheduling
class SharedConfig {
    private static final Logger log = LoggerFactory.getLogger(SharedConfig.class);

    @Bean
    Clock clock() { return Clock.systemUTC(); }

    @Bean
    MapWorld mapWorld(MapsProperties p) {
        long t = System.nanoTime();
        City city = CityGenerator.generate(p.citySize(), p.citySeed());
        CustomizableHierarchy h = CustomizableHierarchy.build(city.graph());
        log.info("map {} ready: {} junctions, {} roads, {} arcs, {} ms", city.edition(), city.graph().nodes, city.graph().edges, h.arcs(), (System.nanoTime() - t) / 1_000_000);
        return new MapWorld(city, h, new SegmentGrid(city.graph()));
    }
}
