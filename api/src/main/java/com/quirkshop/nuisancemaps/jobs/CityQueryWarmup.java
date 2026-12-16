package com.quirkshop.nuisancemaps.jobs;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.quirkshop.nuisancemaps.dto.FeatureCollectionDTO;
import com.quirkshop.nuisancemaps.model.Locale;
import com.quirkshop.nuisancemaps.repository.LocaleRepository;
import com.quirkshop.nuisancemaps.service.Data311Service;
import com.quirkshop.nuisancemaps.service.DataCrimeService;
import com.quirkshop.nuisancemaps.service.SparseQueryPolicy;

import org.locationtech.jts.geom.Point;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class CityQueryWarmup {
    private static final Logger log = LoggerFactory.getLogger(CityQueryWarmup.class);
    private static final int WORLD_PIXELS_AT_CITY_ZOOM = 512 << 12;

    // Measured map container sizes for 390×844 and 1920×1080 browser viewports.
    static final MapViewport PHONE = new MapViewport(390, 699);
    static final MapViewport DESKTOP = new MapViewport(1920, 935);

    record MapViewport(int width, int height) {}
    record Bounds(double south, double west, double north, double east) {}
    private record Target(String city, String viewport, String layer, Bounds bounds, ReportQuery query) {}

    // Wraps the 311 and crime services so the warmup can call both through fetch().
    @FunctionalInterface
    private interface ReportQuery {
        FeatureCollectionDTO fetch(double south, double west, double north, double east,
                LocalDateTime start, LocalDateTime end, int limit);
    }

    private final LocaleRepository locales;
    private final ReportQuery reports;
    private final ReportQuery crimes;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    CityQueryWarmup(LocaleRepository locales, Data311Service reports, DataCrimeService crimes, JdbcTemplate jdbc,
            PlatformTransactionManager transactions) {
        this.locales = locales;
        this.reports = reports::findAllByBoundsOrderByReportedAtDescGeoJSON;
        this.crimes = crimes::findAllByBoundsOrderByReportedAtDescGeoJSON;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setReadOnly(true);
    }

    private List<Target> loadTargets() {
        // /init uses these same locale records to center the city map.
        List<Locale> locations = locales.findAll();
        Point newYork = cityCenter(locations, "New York", "New York");
        Point chicago = cityCenter(locations, "Chicago", "Illinois");
        Bounds newYorkPhone = roundedBounds(newYork, PHONE);
        Bounds newYorkDesktop = roundedBounds(newYork, DESKTOP);
        Bounds chicagoPhone = roundedBounds(chicago, PHONE);
        Bounds chicagoDesktop = roundedBounds(chicago, DESKTOP);
        return List.of(
                new Target("New York", "phone", "311", newYorkPhone, reports),
                new Target("New York", "desktop", "311", newYorkDesktop, reports),
                new Target("New York", "phone", "crime", newYorkPhone, crimes),
                new Target("New York", "desktop", "crime", newYorkDesktop, crimes),
                new Target("Chicago", "phone", "311", chicagoPhone, reports),
                new Target("Chicago", "desktop", "311", chicagoDesktop, reports));
    }

    private static Point cityCenter(List<Locale> locations, String city, String state) {
        List<Point> centers = locations.stream()
                .filter(locale -> city.equals(locale.getCity()) && state.equals(locale.getState()))
                .map(Locale::getLocation)
                .filter(point -> point != null && !point.isEmpty())
                .toList();
        if (centers.size() != 1) {
            throw new IllegalStateException("Expected one locale center for " + city + ", " + state);
        }
        return centers.get(0);
    }

    static Bounds roundedBounds(Point center, MapViewport viewport) {
        double centerY = Math.log(Math.tan(Math.PI / 4 + Math.toRadians(center.getY()) / 2));
        double halfHeight = Math.PI * viewport.height() / WORLD_PIXELS_AT_CITY_ZOOM;
        double halfWidth = 180.0 * viewport.width() / WORLD_PIXELS_AT_CITY_ZOOM;
        double south = Math.toDegrees(Math.atan(Math.sinh(centerY - halfHeight)));
        double north = Math.toDegrees(Math.atan(Math.sinh(centerY + halfHeight)));

        // Match the frontend's outward 0.1° rounding for the initial city zoom.
        return new Bounds(Math.floor(south * 10) / 10, Math.floor((center.getX() - halfWidth) * 10) / 10,
                Math.ceil(north * 10) / 10, Math.ceil((center.getX() + halfWidth) * 10) / 10);
    }

    static LocalDate defaultStartDate(LocalDate endDate) {
        // Match JavaScript Date.setMonth, which rolls an overflowing day into the next month.
        return endDate.withDayOfMonth(1).minusMonths(1).plusDays(endDate.getDayOfMonth() - 1L);
    }

    int run(int recordLimit) {
        if (recordLimit <= 0) {
            throw new IllegalArgumentException("VITE_MAX_DATA_RECORDS must be positive");
        }
        LocalDate end = LocalDate.now(SparseQueryPolicy.ZONE).minusDays(1);
        LocalDate start = defaultStartDate(end);
        long passStart = System.nanoTime();
        List<Target> targets = loadTargets();
        int failures = 0;
        log.info("Warming {} city queries for dates {} through {} with record_limit={}",
                targets.size(), start, end, recordLimit);
        for (Target target : targets) {
            long began = System.nanoTime();
            try {
                FeatureCollectionDTO result = transaction.execute(status -> {
                    jdbc.execute("SET LOCAL statement_timeout = '12s'");
                    jdbc.execute("SET LOCAL lock_timeout = '1s'");
                    Bounds bounds = target.bounds();
                    // query() holds the selected service's method reference.
                    // fetch() invokes its findAllByBoundsOrderByReportedAtDescGeoJSON().
                    return target.query().fetch(bounds.south(), bounds.west(),
                            bounds.north(), bounds.east(), start.atStartOfDay(), end.atStartOfDay(), recordLimit);
                });
                long olderRows = result.getFeatures().stream()
                        .filter(feature -> "older_context".equals(feature.getProperties().getDateMatch()))
                        .count();
                log.info("Warmed city={} viewport={} layer={} elapsed_ms={} rows={} older_rows={}",
                        target.city(), target.viewport(), target.layer(), elapsedMillis(began),
                        result.getFeatures().size(), olderRows);
            } catch (RuntimeException ex) {
                failures++;
                log.warn("Warmup failed city={} viewport={} layer={} elapsed_ms={} error={}",
                        target.city(), target.viewport(), target.layer(), elapsedMillis(began), ex.getMessage());
            }
        }
        log.info("City query warmup finished succeeded={} failed={} elapsed_ms={}",
                targets.size() - failures, failures, elapsedMillis(passStart));
        return failures == 0 ? 0 : 1;
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
