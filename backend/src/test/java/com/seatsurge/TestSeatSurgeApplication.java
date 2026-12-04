package com.seatsurge;

import org.springframework.boot.SpringApplication;

/**
 * Development launcher: starts the application together with its containers.
 *
 * <pre>mvn spring-boot:test-run</pre>
 *
 * Needs only Docker; no docker compose, no locally installed PostgreSQL/Redis/Kafka.
 */
public class TestSeatSurgeApplication {

    public static void main(String[] args) {
        SpringApplication.from(SeatSurgeApplication::main).with(TestcontainersConfig.class).run(args);
    }
}
