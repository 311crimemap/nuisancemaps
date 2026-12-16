package com.quirkshop.nuisancemaps.jobs;

import java.util.concurrent.TimeUnit;

import com.quirkshop.nuisancemaps.repository.LocaleCategoryMinMaxReportedAtRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class LocaleSummaryRefresh {
    private static final Logger log = LoggerFactory.getLogger(LocaleSummaryRefresh.class);

    private final LocaleCategoryMinMaxReportedAtRepository repository;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    LocaleSummaryRefresh(LocaleCategoryMinMaxReportedAtRepository repository, JdbcTemplate jdbc,
            PlatformTransactionManager transactions) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    void run() {
        long began = System.nanoTime();
        log.info("Refreshing locale_category_min_max_reported_at");
        transaction.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL statement_timeout = '6min'");
            jdbc.execute("SET LOCAL lock_timeout = '2s'");
            repository.refreshMaterializedView();
        });
        log.info("Refreshed locale_category_min_max_reported_at elapsed_ms={}",
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began));
    }
}
