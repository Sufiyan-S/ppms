package com.ppms.payroll;

import com.fasterxml.jackson.databind.JsonNode;
import com.ppms.pump.PumpLocation;
import com.ppms.shift.Shift;
import com.ppms.shift.ShiftOperator;
import com.ppms.shift.ShiftOperatorRepository;
import com.ppms.shift.ShiftOperatorRole;
import com.ppms.shift.ShiftRepository;
import com.ppms.shift.ShiftStatus;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.TestDates;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import com.ppms.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The payroll staff picker lists everyone the pump can pay for a period: its own staff, active or not, and staff since
 * moved to another pump of the same owner who worked shifts here in the period. Payroll records carry the staff name.
 */
class PayableStaffIntegrationTest extends ApiIntegrationTest {

    private static final LocalDate TODAY = TestDates.today();

    @Autowired private ShiftRepository shiftRepository;
    @Autowired private ShiftOperatorRepository shiftOperatorRepository;

    private PumpSetup setup;
    private PumpLocation secondPump;

    @BeforeEach
    void createTwoPumpsOfOneOwner() throws Exception {
        setup = createPumpWithStock("0");
        secondPump = pumpLocationRepository.save(PumpLocation.builder()
                .ownerId(setup.owner().getId()).name("Second " + shortId()).address("Ring road").maxDuCount(2).build());
    }

    @Test
    void listsOwnStaffAndStaffMovedAwayWhoWorkedHereInThePeriod() throws Exception {
        User inactive = saveUser(UserRole.OPERATOR, setup.pumpId());
        inactive.setStatus(UserStatus.INACTIVE);
        userRepository.save(inactive);
        User movedOwnShift = saveUser(UserRole.OPERATOR, secondPump.getId());
        saveShift(movedOwnShift, TODAY.minusDays(2));
        User movedJoinedShift = saveUser(UserRole.OPERATOR, secondPump.getId());
        saveJoinedWork(movedJoinedShift, saveShift(setup.operator(), TODAY.minusDays(1)));
        User workedBeforeThePeriod = saveUser(UserRole.OPERATOR, secondPump.getId());
        saveShift(workedBeforeThePeriod, TODAY.minusDays(20));
        User neverWorkedHere = saveUser(UserRole.OPERATOR, secondPump.getId());
        PumpLocation strangersPump = pumpLocationRepository.save(PumpLocation.builder()
                .ownerId(saveUser(UserRole.OWNER, null).getId()).name("Other " + shortId()).address("Elsewhere")
                .maxDuCount(1).build());
        User movedToAnotherOwner = saveUser(UserRole.OPERATOR, strangersPump.getId());
        saveShift(movedToAnotherOwner, TODAY.minusDays(2));

        JsonNode staff = json(payableStaff(TODAY.minusDays(6), TODAY).andExpect(status().isOk()));

        assertThat(ids(staff)).containsExactlyInAnyOrder(setup.admin().getId(), setup.manager().getId(),
                setup.operator().getId(), setup.accountant().getId(), inactive.getId(), movedOwnShift.getId(),
                movedJoinedShift.getId());
        assertThat(ids(staff)).doesNotContain(workedBeforeThePeriod.getId(), neverWorkedHere.getId(),
                movedToAnotherOwner.getId(), setup.owner().getId());
        assertThat(member(staff, inactive).get("active").asBoolean()).isFalse();
        assertThat(member(staff, inactive).get("movedToAnotherPump").asBoolean()).isFalse();
        assertThat(member(staff, movedOwnShift).get("active").asBoolean()).isTrue();
        assertThat(member(staff, movedOwnShift).get("movedToAnotherPump").asBoolean()).isTrue();
        List<String> fields = new ArrayList<>();
        member(staff, setup.operator()).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "fullName", "role", "active", "movedToAnotherPump");
    }

    @Test
    void payrollRecordsNameStaffMovedAwayWithoutTheirPhone() throws Exception {
        User moved = saveUser(UserRole.OPERATOR, setup.pumpId());
        moved.setShift1HourlyRate(new BigDecimal("100.00"));
        moved.setStandardHourlyRate(new BigDecimal("80.00"));
        userRepository.save(moved);
        saveShift(moved, TODAY.minusDays(2));
        perform(post("/api/pumps/{pumpId}/payroll/generate", setup.pumpId()), setup.owner(),
                Map.of("userId", moved.getId(), "periodFrom", TODAY.minusDays(6).toString(), "periodTo", TODAY.toString()))
                .andExpect(status().isCreated());
        moved.setAssignedPumpId(secondPump.getId());
        userRepository.save(moved);

        JsonNode record = json(perform(get("/api/pumps/{pumpId}/payroll", setup.pumpId()), setup.owner())
                .andExpect(status().isOk())).get(0);

        assertThat(record.get("staffName").asText()).isEqualTo(moved.getFullName());
        assertThat(record.has("phoneNumber")).isFalse();
    }

    @Test
    void refusesAPeriodEndingBeforeItStarts() throws Exception {
        payableStaff(TODAY, TODAY.minusDays(1)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYROLL_PERIOD_END_BEFORE_START"));
    }

    private ResultActions payableStaff(LocalDate from, LocalDate to) throws Exception {
        return perform(get("/api/pumps/{pumpId}/payroll/payable-staff", setup.pumpId())
                .param("from", from.toString()).param("to", to.toString()), setup.owner());
    }

    private static List<Long> ids(JsonNode staff) {
        return StreamSupport.stream(staff.spliterator(), false).map(row -> row.get("id").asLong()).toList();
    }

    private static JsonNode member(JsonNode staff, User user) {
        return StreamSupport.stream(staff.spliterator(), false)
                .filter(row -> row.get("id").asLong() == user.getId())
                .findFirst().orElseThrow();
    }

    private Shift saveShift(User operator, LocalDate shiftDate) {
        OffsetDateTime start = shiftDate.atTime(9, 0).atOffset(TestDates.now().getOffset());
        return shiftRepository.save(Shift.builder()
                .pumpId(setup.pumpId())
                .duId(setup.du().getId())
                .operatorId(operator.getId())
                .openedByUserId(setup.manager().getId())
                .shiftDate(shiftDate)
                .actualStartTime(start)
                .actualEndTime(start.plusHours(8))
                .status(ShiftStatus.CLOSED_BALANCED)
                .build());
    }

    private void saveJoinedWork(User operator, Shift shift) {
        shiftOperatorRepository.save(ShiftOperator.builder()
                .shiftId(shift.getId())
                .operatorId(operator.getId())
                .role(ShiftOperatorRole.RELIEF)
                .joinedAt(shift.getActualStartTime().plusHours(2))
                .leftAt(shift.getActualStartTime().plusHours(3))
                .addedByUserId(setup.manager().getId())
                .build());
    }
}
