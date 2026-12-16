package com.quirkshop.nuisancemaps.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;

class CityQueryWarmupTest {
    @ParameterizedTest
    @CsvSource({
        "-73.985428, 40.748817, false, 40.7, -74.1, 40.8, -73.9",
        "-73.985428, 40.748817, true, 40.6, -74.2, 40.9, -73.8",
        "-87.623177, 41.881832, false, 41.8, -87.7, 42.0, -87.5",
        "-87.623177, 41.881832, true, 41.8, -87.8, 42.0, -87.4"
    })
    void matchesFirstRequestBoundsCapturedInTheBrowser(double longitude, double latitude, boolean desktop,
            double south, double west, double north, double east) {
        var center = new GeometryFactory().createPoint(new Coordinate(longitude, latitude));
        var viewport = desktop ? CityQueryWarmup.DESKTOP : CityQueryWarmup.PHONE;
        assertThat(CityQueryWarmup.roundedBounds(center, viewport))
                .isEqualTo(new CityQueryWarmup.Bounds(south, west, north, east));
    }

    @Test
    void matchesBrowserDefaultWindowAtMonthEnd() {
        assertThat(CityQueryWarmup.defaultStartDate(LocalDate.of(2026, 12, 15)))
                .isEqualTo(LocalDate.of(2026, 11, 15));
        assertThat(CityQueryWarmup.defaultStartDate(LocalDate.of(2026, 3, 31)))
                .isEqualTo(LocalDate.of(2026, 3, 3));
    }
}
