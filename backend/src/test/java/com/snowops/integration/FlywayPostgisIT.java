package com.snowops.integration;

import com.snowops.data.TrackingRecords;

import com.snowops.data.TrackingRepository;
import com.snowops.service.IdempotencyService;
import com.snowops.service.WorkSessionService;
import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.web.ApiModels.WorkSessionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FlywayPostgisIT {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgis/postgis:17-3.5")
        .withDatabaseName("snowops_it")
        .withUsername("snowops")
        .withPassword("snowops");

    @LocalServerPort
    int port;

    @Autowired
    TrackingRepository trackingRepository;

    @Autowired
    IdempotencyService idempotencyService;

    @Autowired
    WorkSessionService workSessionService;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("snowops.driver-token-secret", () -> "integration-test-driver-token-secret-32-chars");
        registry.add("snowops.frontend-origin", () -> "http://localhost:5173");
    }

    @Test
    void contextStartsAfterFlywayAndPostgisExtensionIsAvailable() throws Exception {
        assertThat(port).isPositive();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            try (ResultSet result = connection.createStatement().executeQuery(
                "select count(*) from pg_extension where extname = 'postgis'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(1);
            }
            try (ResultSet result = connection.createStatement().executeQuery(
                "select count(*) from user_accounts where username = 'admin'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(1);
            }
        }
    }
    @Test
    void legacyTestMarkerIsMigratedByV42WithoutChangingOldDemoMigration() throws Exception {
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             ResultSet result = connection.createStatement().executeQuery(
                 "select session_mode, reason from work_sessions where id='50000000-0000-0000-0000-000000000003'")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString("session_mode")).isEqualTo("TEST");
            assertThat(result.getString("reason")).isEqualTo("Летний сухой прогон GPS — уборка не выполняется");
        }
    }

    @Test
    void publishedFinancialHistoryCannotBeMutatedAtDatabaseLevel() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID costId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','IT Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','IT Settlement','Europe/Moscow',55,49,15,'it-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_closed_at,driver_input_closed_by,driver_input_close_reason) values ('"
                + sessionId + "','" + settlementId + "','REVIEWED','IT snowfall',300000,0,'it',now(),'it','TEST_SETUP')");
            connection.createStatement().executeUpdate("insert into cost_calculations(id,work_session_id,started_at,ended_at,total_minutes,active_movement_minutes,stopped_minutes,billable_minutes,hourly_rate_kopecks,min_billable_minutes,calculated_amount_kopecks,approval_status) values ('"
                + costId + "','" + sessionId + "',now()-interval '1 hour',now(),60,45,15,60,300000,0,300000,'APPROVED')");
            connection.createStatement().executeUpdate("update work_sessions set status='PUBLISHED' where id='" + sessionId + "'");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update cost_calculations set calculated_amount_kopecks=1 where id='" + costId + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("immutable");
        }
    }

    @Test
    void publishedSessionReportAndAuditAreProtectedAtDatabaseLevel() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID costId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        UUID auditId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Trust Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Trust Settlement','Europe/Moscow',55,49,15,'trust-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_closed_at,driver_input_closed_by,driver_input_close_reason) values ('"
                + sessionId + "','" + settlementId + "','REVIEWED','Snowfall',300000,0,'it',now(),'it','TEST_SETUP')");
            connection.createStatement().executeUpdate("insert into cost_calculations(id,work_session_id,started_at,ended_at,total_minutes,active_movement_minutes,stopped_minutes,billable_minutes,hourly_rate_kopecks,min_billable_minutes,calculated_amount_kopecks,approved_amount_kopecks,approval_status) values ('"
                + costId + "','" + sessionId + "',now()-interval '1 hour',now(),60,45,15,60,300000,0,300000,300000,'APPROVED')");
            connection.createStatement().executeUpdate("insert into reports(id,work_session_id,type,status,title,summary,generated_at) values ('"
                + reportId + "','" + sessionId + "','PUBLIC','DRAFT','Draft','Draft',now())");
            connection.createStatement().executeUpdate("update work_sessions set status='PUBLISHED' where id='" + sessionId + "'");
            connection.createStatement().executeUpdate("insert into report_snapshots(id,work_session_id,revision,schema_version,snapshot_json,snapshot_sha256,snapshot_hmac_sha256,generated_at,published_at,published_by) values ('"
                + snapshotId + "','" + sessionId + "',1,6,'{}','" + "0".repeat(64) + "','" + "1".repeat(64) + "',now(),now(),'it')");
            connection.createStatement().executeUpdate("update reports set status='PUBLISHED', title='Published', summary='Published', published_at=now(), report_snapshot_id='"
                + snapshotId + "', snapshot_sha256='" + "0".repeat(64) + "', snapshot_version=6, published_by='it' where id='" + reportId + "'");
            connection.createStatement().executeUpdate("insert into audit_events(id,work_session_id,settlement_id,event_type,actor,actor_role,details) values ('"
                + auditId + "','" + sessionId + "','" + settlementId + "','SESSION_PUBLISHED','it','SYSTEM_ADMIN','published')");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_sessions set reason='tampered' where id='" + sessionId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update reports set summary='tampered' where id='" + reportId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update audit_events set details='tampered' where id='" + auditId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
        }
    }

    @Test
    void overlappingActiveContractorRatesAreRejectedByDatabase() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID contractorId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Rate Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Rate Settlement','Europe/Moscow',55,49,15,'rate-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into contractors(id,organization_id,name) values ('"
                + contractorId + "','" + organizationId + "','Rate Contractor')");
            connection.createStatement().executeUpdate("insert into contractor_rates(id,contractor_id,settlement_id,valid_from,valid_to,billing_mode,hourly_rate_kopecks,fixed_fee_kopecks,min_billable_minutes,rounding_minutes) values ('"
                + UUID.randomUUID() + "','" + contractorId + "','" + settlementId
                + "','2026-01-01T00:00:00Z','2026-02-01T00:00:00Z','HOURLY',300000,0,0,0)");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into contractor_rates(id,contractor_id,settlement_id,valid_from,valid_to,billing_mode,hourly_rate_kopecks,fixed_fee_kopecks,min_billable_minutes,rounding_minutes) values ('"
                    + UUID.randomUUID() + "','" + contractorId + "','" + settlementId
                    + "','2026-01-15T00:00:00Z','2026-03-01T00:00:00Z','HOURLY',350000,0,0,0)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("overlaps");
        }
    }


    @Test
    void overlappingSeasonBudgetsAreRejectedByDatabase() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Budget Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Budget Settlement','Europe/Moscow',55,49,15,'budget-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into season_budgets(id,settlement_id,season_start,season_end,budget_kopecks) values ('"
                + UUID.randomUUID() + "','" + settlementId + "','2026-10-01','2027-04-30',100000000)");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into season_budgets(id,settlement_id,season_start,season_end,budget_kopecks) values ('"
                    + UUID.randomUUID() + "','" + settlementId + "','2027-04-01','2027-10-01',100000000)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("overlaps");
        }
    }


    @Test
    void activeFinancialDisputeBlocksReviewAndDuplicateActiveDisputes() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Dispute Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Dispute Settlement','Europe/Moscow',55,49,15,'dispute-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_deadline_at) values ('"
                + sessionId + "','" + settlementId + "','COMPLETED','Dispute test',300000,0,'it',now()+interval '6 hours')");
            connection.createStatement().executeUpdate("insert into financial_disputes(id,work_session_id,status,claimed_amount_kopecks,raised_by,reason) values ('"
                + UUID.randomUUID() + "','" + sessionId + "','OPEN',350000,'contractor','Amount mismatch')");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_sessions set status='REVIEWED', driver_input_closed_at=now(), driver_input_closed_by='it', driver_input_close_reason='TEST_REVIEW' where id='" + sessionId + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("active financial dispute");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into financial_disputes(id,work_session_id,status,claimed_amount_kopecks,raised_by,reason) values ('"
                    + UUID.randomUUID() + "','" + sessionId + "','PENDING_SECOND_APPROVAL',360000,'contractor','Duplicate')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uq_financial_disputes_active_session");
        }
    }

    @Test
    void activeDisputeCannotBeOpenedOutsideCompletedWindow() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Closed Window Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Closed Window Settlement','Europe/Moscow',55,49,15,'closed-window-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_closed_at,driver_input_closed_by,driver_input_close_reason) values ('"
                + sessionId + "','" + settlementId + "','REVIEWED','Closed dispute window',300000,0,'it',now(),'it','TEST_SETUP')");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into financial_disputes(id,work_session_id,status,claimed_amount_kopecks,raised_by,reason) values ('"
                    + UUID.randomUUID() + "','" + sessionId + "','OPEN',350000,'contractor','Too late')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("only for completed sessions");
        }
    }

    @Test
    void notificationIdempotencyKeyRejectsDuplicateDeliveryRows() throws Exception {
        String idempotencyKey = "it-" + UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into notification_outbox(id,channel,destination,event_type,payload_json,idempotency_key) values ('"
                + UUID.randomUUID() + "','WEBHOOK','https://example.invalid/hook','IT_EVENT','{}','" + idempotencyKey + "')");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into notification_outbox(id,channel,destination,event_type,payload_json,idempotency_key) values ('"
                    + UUID.randomUUID() + "','WEBHOOK','https://example.invalid/hook','IT_EVENT','{}','" + idempotencyKey + "')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("uk_notification_outbox_idempotency");
        }
    }


    @Test
    void correctedReportChainAndPublishedEvidenceAreDatabaseProtected() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID snapshot1Id = UUID.randomUUID();
        UUID snapshot2Id = UUID.randomUUID();
        UUID oldReportId = UUID.randomUUID();
        UUID replacementId = UUID.randomUUID();
        UUID orphanReplacementReportId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        UUID storageObjectId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Revision Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Revision Settlement','Europe/Moscow',55,49,15,'revision-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_closed_at,driver_input_closed_by,driver_input_close_reason) values ('"
                + sessionId + "','" + settlementId + "','PUBLISHED','Revision test',300000,0,'it',now(),'it','TEST_SETUP')");
            connection.createStatement().executeUpdate("insert into media_storage_objects(id,storage_key,storage_backend,status,expected_sha256,expected_size_bytes,created_at,finalized_at) values ('"
                + storageObjectId + "','revision/" + evidenceId + ".jpg','LOCAL','READY','" + "a".repeat(64) + "',42,now(),now())");
            connection.createStatement().executeUpdate("insert into evidence_media(id,work_session_id,media_type,status,capture_source,captured_at,mime_type,size_bytes,storage_key,sha256,public_visible,expires_at,storage_object_id) values ('"
                + evidenceId + "','" + sessionId + "','PHOTO','APPROVED','PHONE_WEB',now(),'image/jpeg',42,'revision/" + evidenceId + ".jpg','"
                + "a".repeat(64) + "',true,now()+interval '1 day','" + storageObjectId + "')");
            connection.createStatement().executeUpdate("insert into report_snapshots(id,work_session_id,revision,schema_version,snapshot_json,snapshot_sha256,snapshot_hmac_sha256,generated_at,published_at,published_by) values ('"
                + snapshot1Id + "','" + sessionId + "',1,6,'{}','" + "0".repeat(64) + "','" + "1".repeat(64) + "',now(),now(),'it')");
            connection.createStatement().executeUpdate("insert into report_snapshots(id,work_session_id,revision,schema_version,snapshot_json,snapshot_sha256,snapshot_hmac_sha256,generated_at,published_at,published_by,previous_snapshot_id,correction_reason) values ('"
                + snapshot2Id + "','" + sessionId + "',2,6,'{}','" + "2".repeat(64) + "','" + "3".repeat(64) + "',now(),now(),'it','"
                + snapshot1Id + "','Correction')");
            connection.createStatement().executeUpdate("insert into reports(id,work_session_id,type,status,title,summary,generated_at,published_at,report_snapshot_id,revision,snapshot_sha256,snapshot_version,published_by) values ('"
                + oldReportId + "','" + sessionId + "','PUBLIC','PUBLISHED','Revision 1','Revision 1',now(),now(),'" + snapshot1Id + "',1,'"
                + "0".repeat(64) + "',6,'it')");

            connection.setAutoCommit(false);
            connection.createStatement().executeUpdate("update reports set status='REPLACED', correction_reason='Correction' where id='" + oldReportId + "'");
            connection.createStatement().executeUpdate("insert into reports(id,work_session_id,type,status,title,summary,generated_at,published_at,report_snapshot_id,revision,supersedes_report_id,correction_reason,snapshot_sha256,snapshot_version,published_by) values ('"
                + replacementId + "','" + sessionId + "','PUBLIC','PUBLISHED','Revision 2','Revision 2',now(),now(),'" + snapshot2Id + "',2,'"
                + oldReportId + "','Correction','" + "2".repeat(64) + "',6,'it')");
            connection.createStatement().executeUpdate("update reports set replaced_by_report_id='" + replacementId + "' where id='" + oldReportId + "'");
            connection.commit();
            connection.setAutoCommit(true);

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update reports set correction_reason='tampered' where id='" + oldReportId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("Terminal SnowOps report history is immutable");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "delete from reports where id='" + oldReportId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("cannot be deleted");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update report_snapshots set correction_reason='tampered' where id='" + snapshot2Id + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update evidence_media set sha256='" + "f".repeat(64) + "' where id='" + evidenceId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("evidence payload is immutable");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update media_storage_objects set storage_key='tampered/key.jpg' where id='" + storageObjectId + "'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("Storage identity");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into evidence_media(id,work_session_id,media_type,status,capture_source,captured_at,mime_type,size_bytes,storage_key,sha256,public_visible,expires_at) values ('"
                    + UUID.randomUUID() + "','" + sessionId + "','PHOTO','APPROVED','PHONE_WEB',now(),'image/jpeg',43,'late/"
                    + UUID.randomUUID() + ".jpg','" + "b".repeat(64) + "',true,now()+interval '1 day')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("cannot be added after");

            connection.createStatement().executeUpdate("insert into reports(id,work_session_id,type,status,title,summary,generated_at,published_at,report_snapshot_id,revision,snapshot_sha256,snapshot_version,published_by) values ('"
                + orphanReplacementReportId + "','" + sessionId + "','CONTRACTOR','PUBLISHED','Contractor revision','Contractor revision',now(),now(),'"
                + snapshot1Id + "',1,'" + "0".repeat(64) + "',6,'it')");
            connection.setAutoCommit(false);
            connection.createStatement().executeUpdate("update reports set status='REPLACED', correction_reason='Broken chain' where id='"
                + orphanReplacementReportId + "'");
            assertThatThrownBy(connection::commit)
                .isInstanceOf(SQLException.class).hasMessageContaining("must reference its replacement");
            connection.rollback();
            connection.setAutoCommit(true);
        }
    }


    @Test
    void reportSnapshotCannotCrossSessionOrRevisionBoundaries() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID firstSessionId = UUID.randomUUID();
        UUID secondSessionId = UUID.randomUUID();
        UUID firstSnapshotId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('"
                + organizationId + "','Snapshot Scope Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Snapshot Scope Settlement','Europe/Moscow',55,49,15,'snapshot-scope-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_closed_at,driver_input_closed_by,driver_input_close_reason) values ('"
                + firstSessionId + "','" + settlementId + "','PUBLISHED','First',300000,0,'it',now(),'it','TEST_SETUP'),('"
                + secondSessionId + "','" + settlementId + "','PUBLISHED','Second',300000,0,'it',now(),'it','TEST_SETUP')");
            connection.createStatement().executeUpdate("insert into report_snapshots(id,work_session_id,revision,schema_version,snapshot_json,snapshot_sha256,snapshot_hmac_sha256,generated_at,published_at,published_by) values ('"
                + firstSnapshotId + "','" + firstSessionId + "',1,6,'{}','" + "0".repeat(64) + "','" + "1".repeat(64) + "',now(),now(),'it')");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into reports(id,work_session_id,type,status,title,summary,generated_at,published_at,report_snapshot_id,revision,snapshot_sha256,snapshot_version,published_by) values ('"
                    + UUID.randomUUID() + "','" + secondSessionId + "','PUBLIC','PUBLISHED','Wrong session','Wrong session',now(),now(),'"
                    + firstSnapshotId + "',1,'" + "0".repeat(64) + "',6,'it')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("another session or revision");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into reports(id,work_session_id,type,status,title,summary,generated_at,published_at,report_snapshot_id,revision,snapshot_sha256,snapshot_version,published_by) values ('"
                    + UUID.randomUUID() + "','" + firstSessionId + "','PUBLIC','PUBLISHED','Wrong revision','Wrong revision',now(),now(),'"
                    + firstSnapshotId + "',2,'" + "0".repeat(64) + "',6,'it')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("another session or revision");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into reports(id,work_session_id,type,status,title,summary,generated_at,published_at,revision,snapshot_json,snapshot_sha256,snapshot_version,published_by) values ('"
                    + UUID.randomUUID() + "','" + firstSessionId + "','PUBLIC','PUBLISHED','Unsigned','Unsigned',now(),now(),1,'{}','"
                    + "0".repeat(64) + "',6,'it')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("require a shared signed snapshot");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into report_snapshots(id,work_session_id,revision,schema_version,snapshot_json,snapshot_sha256,snapshot_hmac_sha256,generated_at,published_at,published_by,previous_snapshot_id) values ('"
                    + UUID.randomUUID() + "','" + secondSessionId + "',2,6,'{}','" + "2".repeat(64) + "','" + "3".repeat(64) + "',now(),now(),'it','"
                    + firstSnapshotId + "')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("revision chain is inconsistent");
        }
    }

    @Test
    void reviewAndPublicationAreBlockedWhileCoverageRecalculationIsPending() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('"
                + organizationId + "','Coverage Barrier Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Coverage Barrier Settlement','Europe/Moscow',55,49,15,'coverage-barrier-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,driver_input_deadline_at,coverage_recalc_requested_at,coverage_recalc_generation) values ('"
                + sessionId + "','" + settlementId + "','COMPLETED','Barrier test',300000,0,'it',now()+interval '6 hours',now(),3)");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_sessions set status='REVIEWED', driver_input_closed_at=now(), driver_input_closed_by='it', driver_input_close_reason='TEST_REVIEW' where id='" + sessionId + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("coverage recalculation is pending");

            connection.createStatement().executeUpdate("update work_sessions set coverage_recalc_requested_at=null where id='" + sessionId + "'");
            connection.createStatement().executeUpdate("update work_sessions set status='REVIEWED', driver_input_closed_at=now(), driver_input_closed_by='it', driver_input_close_reason='TEST_REVIEW' where id='" + sessionId + "'");
            try (ResultSet result = connection.createStatement().executeQuery(
                "select status from work_sessions where id='" + sessionId + "'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("REVIEWED");
            }

            connection.createStatement().executeUpdate("update work_sessions set coverage_recalc_requested_at=now(), coverage_recalc_generation=4 where id='" + sessionId + "'");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_sessions set status='PUBLISHED' where id='" + sessionId + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("coverage recalculation is pending");
        }
    }

    @Test
    void coverageCompletionKeepsGpsRequestedDuringWorkerRun() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('"
                + organizationId + "','Coverage Generation Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Coverage Generation Settlement','Europe/Moscow',55,49,15,'coverage-generation-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,coverage_recalc_requested_at,coverage_recalc_generation,coverage_claimed_by,coverage_claimed_until) values ('"
                + sessionId + "','" + settlementId + "','ACTIVE','Generation test',300000,0,'it',now()-interval '1 minute',1,'worker-a',now()+interval '5 minutes')");

            connection.createStatement().executeUpdate("update work_sessions set coverage_recalc_generation=2 where id='" + sessionId + "'");
            connection.createStatement().executeUpdate("update work_sessions set coverage_recalc_requested_at=case when coverage_recalc_generation=1 then null else coverage_recalc_requested_at end, coverage_claimed_by=null, coverage_claimed_until=null where id='" + sessionId + "'");
            try (ResultSet result = connection.createStatement().executeQuery(
                "select coverage_recalc_requested_at is not null, coverage_recalc_generation from work_sessions where id='" + sessionId + "'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBoolean(1)).isTrue();
                assertThat(result.getLong(2)).isEqualTo(2);
            }

            connection.createStatement().executeUpdate("update work_sessions set coverage_recalc_requested_at=case when coverage_recalc_generation=2 then null else coverage_recalc_requested_at end where id='" + sessionId + "'");
            try (ResultSet result = connection.createStatement().executeQuery(
                "select coverage_recalc_requested_at is null from work_sessions where id='" + sessionId + "'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBoolean(1)).isTrue();
            }
        }
    }

    @Test
    void databaseRejectsRemovingTheFinalActiveSystemAdministrator() throws Exception {
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.setAutoCommit(false);
            connection.createStatement().executeUpdate(
                "update user_accounts set active=false where username='admin'");
            assertThatThrownBy(connection::commit)
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("at least one active SYSTEM_ADMIN");
            connection.rollback();
            connection.setAutoCommit(true);

            UUID secondAdmin = UUID.randomUUID();
            connection.createStatement().executeUpdate(
                "insert into user_accounts(id,username,password_hash,active) values ('" + secondAdmin
                    + "','it-second-admin','{noop}test',true)");
            connection.createStatement().executeUpdate(
                "insert into user_memberships(user_id,role,active) values ('" + secondAdmin
                    + "','SYSTEM_ADMIN',true)");

            connection.setAutoCommit(false);
            connection.createStatement().executeUpdate(
                "update user_accounts set active=false where username='admin'");
            connection.commit();
            connection.setAutoCommit(true);

            try {
                connection.setAutoCommit(false);
                connection.createStatement().executeUpdate(
                    "update user_memberships set active=false where user_id='" + secondAdmin
                        + "' and role='SYSTEM_ADMIN'");
                assertThatThrownBy(connection::commit)
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("at least one active SYSTEM_ADMIN");
                connection.rollback();
            } finally {
                connection.setAutoCommit(true);
                connection.createStatement().executeUpdate(
                    "update user_accounts set active=true where username='admin'");
                connection.createStatement().executeUpdate(
                    "delete from user_accounts where id='" + secondAdmin + "'");
            }
        }
    }

    @Test
    void gpsAnalyticsStayInsideSessionAndOutsidePauseIntervals() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID roadId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant startedAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant endedAt = Instant.parse("2026-01-10T10:30:00Z");
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('"
                + organizationId + "','GPS Bounds Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','GPS Bounds Settlement','UTC',55,49,15,'gps-bounds-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into road_segments(id,settlement_id,name,geometry,length_meters,priority,winter_active) values ('"
                + roadId + "','" + settlementId + "','Bounds Road',ST_GeomFromText('LINESTRING(49 55,49.01 55)',4326),640,'MAIN',true)");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username,started_at,ended_at,driver_input_deadline_at) values ('"
                + sessionId + "','" + settlementId + "','COMPLETED','GPS bounds',300000,0,'it','" + startedAt + "','" + endedAt + "',now()+interval '6 hours')");
            connection.createStatement().executeUpdate("insert into work_session_road_scope(work_session_id,road_segment_id,road_name_snapshot,geometry_snapshot,length_snapshot,priority_snapshot,winter_active_snapshot) values ('"
                + sessionId + "','" + roadId + "','Bounds Road',ST_GeomFromText('LINESTRING(49 55,49.01 55)',4326),640,'MAIN',true)");
            connection.createStatement().executeUpdate("insert into work_session_pauses(work_session_id,started_at,ended_at) values ('"
                + sessionId + "','2026-01-10T10:10:00Z','2026-01-10T10:20:00Z')");

            String[] timestamps = {
                "2026-01-10T09:59:00Z", "2026-01-10T10:05:00Z", "2026-01-10T10:15:00Z",
                "2026-01-10T10:25:00Z", "2026-01-10T10:31:00Z"
            };
            for (int index = 0; index < timestamps.length; index++) {
                double lon = 49.001 + index * 0.001;
                connection.createStatement().executeUpdate("insert into gps_points(id,work_session_id,recorded_at,position,accuracy_m,speed_mps,source,quality_status,assigned_road_segment_id,trust_level) values ('"
                    + UUID.randomUUID() + "','" + sessionId + "','" + timestamps[index]
                    + "',ST_GeomFromText('POINT(" + lon + " 55)',4326),100,3,'BROWSER','ACCEPTED','"
                    + roadId + "','BROWSER_WEAK')");
            }
        }

        assertThat(trackingRepository.coverageCandidatesForSession(sessionId, 80, 150))
            .extracting(TrackingRecords.SessionCoverageCandidate::recordedAt)
            .containsExactly(Instant.parse("2026-01-10T10:05:00Z"), Instant.parse("2026-01-10T10:25:00Z"));
        assertThat(trackingRepository.lowAccuracyCountsForSession(sessionId, 60))
            .containsEntry(roadId, 2).hasSize(1);
        assertThat(trackingRepository.gpsPoints(sessionId))
            .extracting(com.snowops.model.GpsPoint::getRecordedAt)
            .containsExactly(Instant.parse("2026-01-10T10:05:00Z"), Instant.parse("2026-01-10T10:25:00Z"));
        assertThat(trackingRepository.countQuality(sessionId, com.snowops.common.DomainEnums.GpsQualityStatus.ACCEPTED))
            .isEqualTo(2);
        assertThat(trackingRepository.closestRoadToLatestPoint(sessionId, 80))
            .contains(roadId);
        var latestAfterPause = trackingRepository.latestAcceptedPoint(sessionId, Instant.parse("2026-01-10T10:26:00Z"));
        assertThat(latestAfterPause).isPresent();
        assertThat(latestAfterPause.orElseThrow().recordedAt())
            .isEqualTo(Instant.parse("2026-01-10T10:25:00Z"));
        assertThat(trackingRepository.latestAcceptedPoint(sessionId, Instant.parse("2026-01-10T10:21:00Z")))
            .isEmpty();
        assertThat(trackingRepository.nextAcceptedPoint(sessionId, Instant.parse("2026-01-10T10:06:00Z")))
            .isEmpty();
        var nextAfterPause = trackingRepository.nextAcceptedPoint(sessionId, Instant.parse("2026-01-10T10:21:00Z"));
        assertThat(nextAfterPause).isPresent();
        assertThat(nextAfterPause.orElseThrow().recordedAt())
            .isEqualTo(Instant.parse("2026-01-10T10:25:00Z"));
    }

    @Test
    void workSessionModeCanChangeOnlyWhileRemainingPlanned() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID plannedSessionId = UUID.randomUUID();
        UUID simultaneousStartSessionId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('"
                + organizationId + "','Session Mode Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Session Mode Settlement','UTC',55,49,15,'session-mode-" + settlementId + "')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,session_mode,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username) values ('"
                + plannedSessionId + "','" + settlementId + "','PLANNED','REAL','Mode transition',300000,0,'it')");
            connection.createStatement().executeUpdate("update work_sessions set session_mode='TEST' where id='" + plannedSessionId + "'");
            connection.createStatement().executeUpdate("update work_sessions set status='STARTED', started_at=now() where id='" + plannedSessionId + "'");

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_sessions set session_mode='REAL' where id='" + plannedSessionId + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("mode is immutable after start");

            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,status,session_mode,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username) values ('"
                + simultaneousStartSessionId + "','" + settlementId + "','PLANNED','REAL','Atomic start guard',300000,0,'it')");
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_sessions set session_mode='TEST', status='STARTED', started_at=now() where id='" + simultaneousStartSessionId + "'"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("mode is immutable after start");
        }
    }



    @Test
    void concurrentIdempotencyReplayExecutesActionExactlyOnce() throws Exception {
        String key = "parallel-" + UUID.randomUUID();
        AtomicInteger actions = new AtomicInteger();
        CountDownLatch actionStarted = new CountDownLatch(1);
        CountDownLatch releaseAction = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ReplayResult> first = executor.submit(() -> idempotencyService.execute(
                "integration-user", "integration:parallel", key, Map.of("value", 1),
                ReplayResult.class, () -> {
                    actions.incrementAndGet();
                    actionStarted.countDown();
                    await(releaseAction);
                    return new ReplayResult("first-result");
                }));
            assertThat(actionStarted.await(10, TimeUnit.SECONDS)).isTrue();

            Future<ReplayResult> second = executor.submit(() -> idempotencyService.execute(
                "integration-user", "integration:parallel", key, Map.of("value", 1),
                ReplayResult.class, () -> {
                    actions.incrementAndGet();
                    return new ReplayResult("must-not-run");
                }));

            Thread.sleep(150);
            releaseAction.countDown();

            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(new ReplayResult("first-result"));
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(new ReplayResult("first-result"));
            assertThat(actions).hasValue(1);
        } finally {
            releaseAction.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void idempotencyRejectsChangedBodyAndCorruptedReceipt() throws Exception {
        String changedBodyKey = "changed-" + UUID.randomUUID();
        idempotencyService.execute("integration-user", "integration:changed", changedBodyKey,
            Map.of("value", 1), ReplayResult.class, () -> new ReplayResult("stored"));

        assertThatThrownBy(() -> idempotencyService.execute("integration-user", "integration:changed", changedBodyKey,
            Map.of("value", 2), ReplayResult.class, () -> new ReplayResult("wrong")))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("IDEMPOTENCY_KEY_REUSED");

        String corruptKey = "corrupt-" + UUID.randomUUID();
        idempotencyService.execute("integration-user", "integration:corrupt", corruptKey,
            Map.of("value", 1), ReplayResult.class, () -> new ReplayResult("stored"));
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("""
                update api_idempotency_keys
                set response_ciphertext='v1.invalid-envelope'
                where actor='integration-user' and operation_name='integration:corrupt'
                  and idempotency_key='%s'
                """.formatted(corruptKey));
        }
        assertThatThrownBy(() -> idempotencyService.execute("integration-user", "integration:corrupt", corruptKey,
            Map.of("value", 1), ReplayResult.class, () -> new ReplayResult("wrong")))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isIn("IDEMPOTENCY_RECEIPT_INVALID", "IDEMPOTENCY_DECRYPTION_FAILED");
    }

    @Test
    void concurrentSessionCreationCannotSplitOperationWeather() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID weatherOneId = UUID.randomUUID();
        UUID weatherTwoId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        try (Connection setup = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            setup.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Weather Race Org','KP')");
            setup.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementId + "','" + organizationId + "','Weather Race Settlement','UTC',55,49,15,'weather-race-" + settlementId + "')");
            setup.createStatement().executeUpdate("insert into road_segments(id,settlement_id,name,geometry,length_meters,priority,winter_active) values ('"
                + UUID.randomUUID() + "','" + settlementId + "','Race Road',ST_GeomFromText('LINESTRING(49 55,49.001 55.001)',4326),100,'PRIMARY',true)");
            setup.createStatement().executeUpdate("insert into weather_events(id,settlement_id,type,source,started_at) values ('"
                + weatherOneId + "','" + settlementId + "','SNOWFALL','MANUAL',now())");
            setup.createStatement().executeUpdate("insert into weather_events(id,settlement_id,type,source,started_at) values ('"
                + weatherTwoId + "','" + settlementId + "','BLIZZARD','MANUAL',now())");
            setup.createStatement().executeUpdate("insert into work_operations(id,settlement_id,status,reason,created_by_username) values ('"
                + operationId + "','" + settlementId + "','PLANNED','Concurrent weather binding','it')");
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (Connection blocker = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            blocker.setAutoCommit(false);
            blocker.createStatement().executeQuery("select id from work_operations where id='" + operationId + "' for update");

            Future<?> first = executor.submit(() -> workSessionService.create(sessionRequest(settlementId, operationId, weatherOneId), "it-one"));
            Future<?> second = executor.submit(() -> workSessionService.create(sessionRequest(settlementId, operationId, weatherTwoId), "it-two"));
            Thread.sleep(200);
            blocker.commit();

            int successes = 0;
            int mismatches = 0;
            for (Future<?> future : new Future<?>[]{first, second}) {
                try {
                    future.get(20, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException exception) {
                    Throwable cause = rootCause(exception);
                    assertThat(cause).isInstanceOf(DomainException.class);
                    assertThat(((DomainException) cause).code()).isEqualTo("OPERATION_WEATHER_MISMATCH");
                    mismatches++;
                }
            }
            assertThat(successes).isEqualTo(1);
            assertThat(mismatches).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             ResultSet result = connection.createStatement().executeQuery("""
                 select o.weather_event_id, count(w.id), count(distinct w.weather_event_id)
                 from work_operations o
                 left join work_sessions w on w.operation_id=o.id
                 where o.id='%s'
                 group by o.weather_event_id
                 """.formatted(operationId))) {
            assertThat(result.next()).isTrue();
            assertThat(result.getObject(1)).isNotNull();
            assertThat(result.getInt(2)).isEqualTo(1);
            assertThat(result.getInt(3)).isEqualTo(1);
        }
    }

    @Test
    void v43DatabaseGuardsOperationWeatherAndSettlementBoundaries() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID settlementOne = UUID.randomUUID();
        UUID settlementTwo = UUID.randomUUID();
        UUID weatherOne = UUID.randomUUID();
        UUID weatherTwo = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        UUID childWithoutWeather = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','V43 Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementOne + "','" + organizationId + "','V43 One','UTC',55,49,15,'v43-one-" + settlementOne + "')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + settlementTwo + "','" + organizationId + "','V43 Two','UTC',55,49,15,'v43-two-" + settlementTwo + "')");
            connection.createStatement().executeUpdate("insert into weather_events(id,settlement_id,type,source,started_at) values ('"
                + weatherOne + "','" + settlementOne + "','SNOWFALL','MANUAL',now())");
            connection.createStatement().executeUpdate("insert into weather_events(id,settlement_id,type,source,started_at) values ('"
                + weatherTwo + "','" + settlementTwo + "','SNOWFALL','MANUAL',now())");
            connection.createStatement().executeUpdate("insert into work_operations(id,settlement_id,status,reason,created_by_username) values ('"
                + operation + "','" + settlementOne + "','PLANNED','V43 guard','it')");
            connection.createStatement().executeUpdate("insert into work_sessions(id,settlement_id,operation_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username) values ('"
                + childWithoutWeather + "','" + settlementOne + "','" + operation + "','PLANNED','inherit weather',300000,0,'it')");

            connection.createStatement().executeUpdate("update work_operations set weather_event_id='" + weatherOne + "' where id='" + operation + "'");
            try (ResultSet result = connection.createStatement().executeQuery(
                "select weather_event_id from work_sessions where id='" + childWithoutWeather + "'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getObject(1).toString()).isEqualTo(weatherOne.toString());
            }

            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "update work_operations set weather_event_id='" + weatherTwo + "' where id='" + operation + "'"))
                .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> connection.createStatement().executeUpdate(
                "insert into work_sessions(id,settlement_id,operation_id,weather_event_id,status,reason,hourly_rate_kopecks,min_billable_minutes,created_by_username) values ('"
                    + UUID.randomUUID() + "','" + settlementTwo + "','" + operation + "','" + weatherTwo
                    + "','PLANNED','cross tenant',300000,0,'it')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("same settlement");
        }
    }

    private static WorkSessionRequest sessionRequest(UUID settlementId, UUID operationId, UUID weatherId) {
        return new WorkSessionRequest(settlementId, operationId, null, weatherId, null, null, null, "Integration driver", "Concurrent weather test", WorkSessionMode.TEST, 3_000, 0, BillingMode.HOURLY, 0L, 0, 10000, null, null, false, 60, false, 10, 60);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for integration test latch");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Integration test interrupted", exception);
        }
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) current = current.getCause();
        return current;
    }

    public record ReplayResult(String value) {}

}
