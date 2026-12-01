package com.ppms.shift;

import com.ppms.dayclose.DayClose;
import com.ppms.dayclose.DayCloseRepository;
import com.ppms.dayclose.DayCloseStatus;
import com.ppms.pump.TankStatus;
import com.ppms.pump.UndergroundTank;
import com.ppms.support.ApiIntegrationTest;
import com.ppms.support.TestDates;
import com.ppms.user.User;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Opening, joining and handing over shifts, and the rows each one locks so concurrent requests take turns. */
class ShiftOpeningGuardsIntegrationTest extends ApiIntegrationTest {

    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ShiftRepository shiftRepository;
    @Autowired private DayCloseRepository dayCloseRepository;

    private PumpSetup setup;

    @BeforeEach
    void createPump() throws Exception {
        setup = createPumpWithStock("1000");
        loginAs(setup.manager());
        loginAs(setup.owner());
    }

    @Test
    void openingAShiftWaitsWhileTheOperatorsRowIsLocked() throws Exception {
        ResultActions opened = whileLocked(() -> userRepository.findByIdForUpdate(setup.operator().getId()), this::open);

        opened.andExpect(status().is2xxSuccessful());
    }

    @Test
    void addingAnOperatorToAShiftWaitsWhileTheirRowIsLocked() throws Exception {
        long shiftId = json(open().andExpect(status().is2xxSuccessful())).get("id").asLong();
        User helper = saveUser(UserRole.OPERATOR, setup.pumpId());

        ResultActions added = whileLocked(() -> userRepository.findByIdForUpdate(helper.getId()), () ->
                perform(post("/api/pumps/{pumpId}/shifts/{shiftId}/operators", setup.pumpId(), shiftId), setup.manager(),
                        Map.of("operatorId", helper.getId())));

        added.andExpect(status().isCreated());
    }

    @Test
    void openingAShiftWaitsForAPriceChangeHoldingThePumpRow() throws Exception {
        ResultActions opened = whileLocked(() -> pumpLocationRepository.findByIdForUpdate(setup.pumpId()), this::open);

        opened.andExpect(status().is2xxSuccessful());
    }

    @Test
    void aPriceChangeWaitsForTheShiftOpenHoldingThePumpRow() throws Exception {
        ResultActions priced = whileLocked(() -> pumpLocationRepository.findByIdForUpdate(setup.pumpId()), () ->
                perform(post("/api/pumps/{pumpId}/fuel-prices", setup.pumpId()), setup.owner(),
                        Map.of("fuelType", "PETROL", "pricePerUnit", new BigDecimal("101.00"), "confirmed", true)));

        priced.andExpect(status().is2xxSuccessful());
    }

    @Test
    void handoverToANozzleWhoseTankWasDisabledIsRefusedAndTheOutgoingShiftStaysOpen() throws Exception {
        long shiftId = json(open().andExpect(status().is2xxSuccessful())).get("id").asLong();
        UndergroundTank tank = tankRepository.findById(setup.tank().getId()).orElseThrow();
        tank.setStatus(TankStatus.INACTIVE);
        tankRepository.save(tank);

        perform(post("/api/pumps/{pumpId}/handovers", setup.pumpId()), setup.manager(),
                Map.of("outgoingShiftId", shiftId, "incomingOperatorId", saveUser(UserRole.OPERATOR, setup.pumpId()).getId(),
                        "physicalCashVerified", true, "meterReadingsVerified", true,
                        "closing", closing("1010.000", "1000.00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOZZLE_TANK_INACTIVE"));
        assertThat(shiftRepository.findById(shiftId).orElseThrow().getStatus()).isEqualTo(ShiftStatus.OPEN);
    }

    @Test
    void discrepancyOfAClosedDayCannotBeResolvedUntilTheDayIsReopened() throws Exception {
        long shiftId = json(open().andExpect(status().is2xxSuccessful())).get("id").asLong();
        Map<String, Object> close = new HashMap<>(closing("1010.000", "900.00"));
        close.put("discrepancyReason", "Short");
        perform(post("/api/pumps/{pumpId}/shifts/{id}/close", setup.pumpId(), shiftId), setup.manager(), close)
                .andExpect(status().isOk());
        dayCloseRepository.save(DayClose.builder()
                .pumpId(setup.pumpId())
                .businessDate(TestDates.today())
                .status(DayCloseStatus.CLOSED)
                .currentVersion(1)
                .closedByUserId(setup.manager().getId())
                .closedAt(TestDates.now())
                .build());

        perform(patch("/api/pumps/{pumpId}/shifts/{id}/discrepancy-resolution", setup.pumpId(), shiftId), setup.owner(),
                Map.of("resolutionAction", "WAIVED", "resolutionNote", "Counted wrong"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DAY_CLOSED"));
    }

    private ResultActions open() throws Exception {
        return perform(post("/api/pumps/{pumpId}/shifts/open", setup.pumpId()), setup.manager(),
                Map.of("duId", setup.du().getId(), "nozzleIds", List.of(setup.nozzle().getId()),
                        "operatorId", setup.operator().getId()));
    }

    private Map<String, Object> closing(String endReading, String cash) {
        Map<String, Object> close = new HashMap<>();
        close.put("fuelReadings", List.of(Map.of("nozzleId", setup.nozzle().getId(), "endReading", new BigDecimal(endReading))));
        close.put("cashCollected", new BigDecimal(cash));
        close.put("upiCollected", BigDecimal.ZERO);
        close.put("cardCollected", BigDecimal.ZERO);
        close.put("fleetCardCollected", BigDecimal.ZERO);
        close.put("creditTotal", BigDecimal.ZERO);
        return close;
    }

    /** Runs the request while another transaction holds a row lock: it must wait, then finish once the lock is let go. */
    private ResultActions whileLocked(Runnable lockRow, Callable<ResultActions> request) throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                lockRow.run();
                locked.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            Future<ResultActions> pending = pool.submit(request);
            assertThatThrownBy(() -> pending.get(1500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            return pending.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
