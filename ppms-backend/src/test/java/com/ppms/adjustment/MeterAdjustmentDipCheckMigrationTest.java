package com.ppms.adjustment;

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

/** V66 on a database at V65 that already holds a meter adjustment: its new columns stay empty and are checked. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestContainerConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MeterAdjustmentDipCheckMigrationTest {

    @Autowired private PostgreSQLContainer<?> postgres;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String database;
    private SingleConnectionDataSource dataSource;
    private JdbcTemplate db;

    @BeforeEach
    void createDatabase() {
        database = "v66_meter_dip_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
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
    void existingAdjustmentHasNoDipCheckAndALinkMustNameARealDipCheck() {
        migrate("65");
        Long ownerId = db.queryForObject("""
                INSERT INTO users (employee_id, full_name, phone_number, password_hash, role, status, date_of_joining)
                VALUES ('EMP-1', 'Owner', '8000000001', 'hash', 'OWNER', 'ACTIVE', DATE '2026-01-01') RETURNING id
                """, Long.class);
        Long pumpId = db.queryForObject("INSERT INTO pump_locations (owner_id, name, address) VALUES (?, 'Pump', 'Road') RETURNING id",
                Long.class, ownerId);
        Long duId = db.queryForObject("INSERT INTO dispensary_units (pump_id, du_number, name) VALUES (?, 1, 'DU-1') RETURNING id",
                Long.class, pumpId);
        Long nozzleId = db.queryForObject("INSERT INTO nozzles (du_id, nozzle_number, fuel_type) VALUES (?, 1, 'PETROL') RETURNING id",
                Long.class, duId);
        Long adjustmentId = db.queryForObject("""
                INSERT INTO nozzle_reading_adjustments (pump_id, nozzle_id, adjustment_type, fuel_type, previous_reading,
                                                        new_reading, reason, recorded_by_user_id)
                VALUES (?, ?, 'RESET', 'PETROL', 1000, 0, 'Meter replaced', ?) RETURNING id
                """, Long.class, pumpId, nozzleId, ownerId);

        migrate("66");

        assertThat(db.queryForMap("""
                SELECT dip_check_id, old_meter_final_reading, dispensed_after_last_close, new_meter_max_value
                FROM nozzle_reading_adjustments WHERE id = ?""", adjustmentId).values()).containsOnlyNulls();
        assertThatThrownBy(() -> db.update("UPDATE nozzle_reading_adjustments SET dip_check_id = -1 WHERE id = ?",
                adjustmentId)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("UPDATE nozzle_reading_adjustments SET dispensed_after_last_close = -0.001 WHERE id = ?",
                adjustmentId)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(db.queryForList("SELECT unnest(enum_range(NULL::notification_type))::text", String.class))
                .contains("METER_ADJUSTMENT_REQUESTED", "DIP_CHECK_VARIANCE");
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
