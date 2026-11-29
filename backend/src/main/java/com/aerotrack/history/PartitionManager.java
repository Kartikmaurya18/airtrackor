package com.aerotrack.history;

import com.aerotrack.config.AeroTrackProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps daily partitions of aircraft_position ahead of time (yesterday to two days ahead, UTC) and enforces
 * retention by dropping whole old partitions. Runs at startup and every hour. The SQL lives in the migration
 * (aerotrack_ensure_position_partitions / aerotrack_drop_position_partitions).
 */
@Component
@ConditionalOnProperty(name = "aerotrack.history.enabled", havingValue = "true")
public class PartitionManager implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(PartitionManager.class);

    private final JdbcClient jdbc;
    private final int keepDays;

    public PartitionManager(JdbcClient jdbc, AeroTrackProperties props) {
        this.jdbc = jdbc;
        this.keepDays = (int) Math.max(1, props.history().retention().toDays());
    }

    @Override
    public void afterPropertiesSet() {
        maintain();
    }

    @Scheduled(cron = "0 5 * * * *", zone = "UTC")
    public void maintain() {
        try {
            Integer created = jdbc.sql("SELECT aerotrack_ensure_position_partitions(1, 2)").query(Integer.class).single();
            Integer dropped = jdbc.sql("SELECT aerotrack_drop_position_partitions(?)").param(keepDays)
                    .query(Integer.class).single();
            int gaps = jdbc.sql("DELETE FROM history_gap WHERE gap_end < now() - make_interval(days => ?)")
                    .param(keepDays).update();
            if (created > 0 || dropped > 0 || gaps > 0) {
                log.info("History: created {} partitions, dropped {}, removed {} old gap records (retention {} days)",
                        created, dropped, gaps, keepDays);
            }
        } catch (RuntimeException e) {
            log.warn("Partition maintenance failed: {}", e.getMessage());
        }
    }
}
