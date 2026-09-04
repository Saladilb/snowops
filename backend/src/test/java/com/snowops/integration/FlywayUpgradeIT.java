package com.snowops.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FlywayUpgradeIT {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgis/postgis:17-3.5")
        .withDatabaseName("snowops_upgrade_it")
        .withUsername("snowops")
        .withPassword("snowops");

    @BeforeEach
    void migrateBaselineToV42() {
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load()
            .clean();
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("42"))
            .load()
            .migrate();
    }

    @Test
    void v43NormalizesOneConsistentLegacyWeatherEvent() throws Exception {
        LegacyAggregate aggregate = seedLegacyAggregate(false);

        migrateLatest();

        try (Connection connection = connection();
             ResultSet result = connection.createStatement().executeQuery("""
                 select o.weather_event_id, count(distinct w.weather_event_id)
                 from work_operations o
                 join work_sessions w on w.operation_id=o.id
                 where o.id='%s'
                 group by o.weather_event_id
                 """.formatted(aggregate.operationId()))) {
            assertThat(result.next()).isTrue();
            assertThat(result.getObject(1).toString()).isEqualTo(aggregate.firstWeatherId().toString());
            assertThat(result.getInt(2)).isEqualTo(1);
        }
    }

    @Test
    void v43FailsClosedForAmbiguousLegacyWeatherEvents() throws Exception {
        seedLegacyAggregate(true);

        assertThatThrownBy(this::migrateLatest)
            .hasStackTraceContaining("multiple weather events and cannot be normalized automatically");
    }

    private LegacyAggregate seedLegacyAggregate(boolean ambiguous) throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID firstWeatherId = UUID.randomUUID();
        UUID secondWeatherId = UUID.randomUUID();
        try (Connection connection = connection()) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Upgrade Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Upgrade Settlement','UTC',55,49,15,'upgrade-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into weather_events(id,settlement_id,type,source,started_at) values ('"
                + firstWeatherId + "','" + settlementId + "','SNOWFALL','MANUAL',now())");
            connection.createStatement().executeUpdate("insert into weather_events(id,settlement_id,type,source,started_at) values ('"
                + secondWeatherId + "','" + settlementId + "','BLIZZARD','MANUAL',now())");
            connection.createStatement().executeUpdate("insert into work_operations(id,settlement_id,status,reason,created_by_username) values ('"
                + operationId + "','" + settlementId + "','PLANNED','Legacy weather','it')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,operation_id,weather_event_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username) values ('"
                + UUID.randomUUID() + "','" + settlementId + "','" + operationId + "','" + firstWeatherId
                + "','PLANNED','Legacy first',300000,0,'it')");
            if (ambiguous) {
                connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,operation_id,weather_event_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username) values ('"
                    + UUID.randomUUID() + "','" + settlementId + "','" + operationId + "','" + secondWeatherId
                    + "','PLANNED','Legacy second',300000,0,'it')");
            }
        }
        return new LegacyAggregate(operationId, firstWeatherId);
    }

    private void migrateLatest() {
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration")
            .load()
            .migrate();
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private record LegacyAggregate(UUID operationId, UUID firstWeatherId) {}
}
