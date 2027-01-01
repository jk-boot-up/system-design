package com.jkbootup.maps.core;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.CityGenerator;
import com.jkbootup.maps.core.route.CustomizableHierarchy;

/** A small city that all tests share, because building it once is enough: it never changes. */
public final class TestCity {
    public static final City CITY = CityGenerator.generate(80, 7);
    public static final CustomizableHierarchy HIERARCHY = CustomizableHierarchy.build(CITY.graph());

    private TestCity() {}
}
