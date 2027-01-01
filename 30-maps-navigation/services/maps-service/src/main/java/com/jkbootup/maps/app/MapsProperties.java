package com.jkbootup.maps.app;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * @param operatorToken secret of the people who may close roads and start jams; without it those calls are refused
 */
@Validated
@ConfigurationProperties("maps")
public record MapsProperties(
        @NotNull @DefaultValue("navigation") Role role,
        @DefaultValue("200") @Min(40) @Max(600) int citySize,
        @DefaultValue("20260") long citySeed,
        @DefaultValue("localhost:22092") String kafka,
        @DefaultValue("") String operatorToken,
        @DefaultValue("5s") Duration publishEvery,
        @DefaultValue("2s") Duration closuresEvery,
        @DefaultValue("48MB") org.springframework.util.unit.DataSize tileCache,
        @DefaultValue("true") boolean classicHierarchy,
        @DefaultValue Fleet fleet) {

    public enum Role { NAVIGATION, TRAFFIC, FLEET }

    /**
     * @param corridorShare the part of the vehicles that go back and forth over the main bridge, so that one road has enough witnesses with a small fleet
     */
    public record Fleet(
            @DefaultValue("250") int vehicles,
            @DefaultValue("0.4") double corridorShare,
            @DefaultValue("2s") Duration reportEvery,
            @DefaultValue("8") double noiseMetres,
            @DefaultValue("http://localhost:22081") String navigationUrl,
            @DefaultValue("http://localhost:22083") String trafficUrl) {}
}
