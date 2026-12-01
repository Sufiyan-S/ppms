package com.ppms.shift;

import com.ppms.support.PostgresTestContainerConfig;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V64 on a database at V63 that already holds a pump: the pump alerts on shift cash beyond ₹10, never below ₹0. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestContainerConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ShiftCashDiscrepancyAlertMigrationTest {

    @Autowired private PostgreSQLContainer<?> postgres;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String database;
    private SingleConnectionDataSource dataSource;
    private JdbcTemplate db;

    @BeforeEach
    void createDatabase() {
        database = "v64_shift_cash_alert_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbcTemplate.execute("CREATE DATABASE " + database);
        dataSource = new SingleConnectionDataSource(
                "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
                        + "/" + database,
                postgres.getUsername(), postgres.getPassword(), true);
        db = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void dropDatabase() {
        dataSource.destroy();
        jdbcTemplate.execute("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)");
    }

    @Test
    void existingPumpAlertsAboveTenRupeesAndANegativeThresholdIsRefused() {
        migrate("63");
        Long ownerId = db.queryForObject("""
                INSERT INTO users (employee_id, full_name, phone_number, password_hash, role, status, date_of_joining)
                VALUES ('EMP-1', 'Owner', '8000000001', 'hash', 'OWNER', 'ACTIVE', DATE '2026-01-01') RETURNING id
                """, Long.class);
        Long pumpId = db.queryForObject("INSERT INTO pump_locations (owner_id, name, address) VALUES (?, 'Pump', 'Road') RETURNING id",
                Long.class, ownerId);

        migrate("64");

        assertThat(db.queryForObject("SELECT shift_discrepancy_alert_threshold FROM pump_locations WHERE id = ?", String.class,
                pumpId)).isEqualTo("10.00");
        assertThatThrownBy(() -> db.update("UPDATE pump_locations SET shift_discrepancy_alert_threshold = -0.01 WHERE id = ?",
                pumpId)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(db.queryForList("SELECT unnest(enum_range(NULL::notification_type))::text", String.class))
                .contains("SHIFT_CASH_DISCREPANCY");
    }

    private void migrate(String target) {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .ignoreMigrationPatterns("*:missing")
                .target(target)
                .load()
                .migrate();
    }
}
