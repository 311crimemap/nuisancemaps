package com.quirkshop.nuisancemaps.jobs;

import com.quirkshop.nuisancemaps.NuisancemapsApplication;
import com.quirkshop.nuisancemaps.service.Data311Service;
import com.quirkshop.nuisancemaps.service.DataCrimeService;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;

public class DatabaseJobApplication {
    public static void main(String[] args) {
        if (args.length == 0 || !("warm-city-queries".equals(args[0]) || "refresh-locale-summary".equals(args[0]))) {
            throw new IllegalArgumentException("Expected warm-city-queries or refresh-locale-summary");
        }

        int exitCode;
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(JobConfiguration.class)
                .web(WebApplicationType.NONE)
                .profiles("map-database-job")
                .run(args)) {
            if ("warm-city-queries".equals(args[0])) {
                int recordLimit = context.getEnvironment().getRequiredProperty("VITE_MAX_DATA_RECORDS", Integer.class);
                exitCode = context.getBean(CityQueryWarmup.class).run(recordLimit);
            } else {
                context.getBean(LocaleSummaryRefresh.class).run();
                exitCode = 0;
            }
        }
        System.exit(exitCode);
    }

    // Explicit imports keep the web application and worker scheduler out of the job.
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackageClasses = NuisancemapsApplication.class)
    @Import({CityQueryWarmup.class, Data311Service.class, DataCrimeService.class, LocaleSummaryRefresh.class})
    static class JobConfiguration {}
}
