package com.aerotrack;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.util.TimeZone;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AeroTrackApplication {

    public static void main(String[] args) {
        // Run in UTC. On Windows the JVM default can be "Asia/Calcutta", an old alias that PostgreSQL 18 rejects
        // when the JDBC driver sends it at connect time (decision D-013). All times in the app are UTC instants.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(AeroTrackApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
