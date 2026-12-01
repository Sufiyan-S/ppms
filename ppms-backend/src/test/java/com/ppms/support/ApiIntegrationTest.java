package com.ppms.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ppms.auth.JwtCookieSupport;
import com.ppms.fuel.FuelType;
import com.ppms.pump.DispensaryUnit;
import com.ppms.pump.DispensaryUnitRepository;
import com.ppms.pump.Nozzle;
import com.ppms.pump.NozzleRepository;
import com.ppms.pump.PumpLocation;
import com.ppms.pump.PumpLocationRepository;
import com.ppms.pump.PumpShiftDefinition;
import com.ppms.pump.PumpShiftDefinitionRepository;
import com.ppms.pump.TankStatus;
import com.ppms.pump.UndergroundTank;
import com.ppms.pump.UndergroundTankRepository;
import com.ppms.shift.Shift;
import com.ppms.shift.ShiftRepository;
import com.ppms.shift.ShiftStatus;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import com.ppms.user.UserRole;
import com.ppms.user.UserStatus;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base for HTTP-level integration tests: a real Postgres, the full security chain, and a ready pump
 * (owner, staff, one petrol tank with stock, one DU with a mapped nozzle, a price and an all-day shift).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestContainerConfig.class)
public abstract class ApiIntegrationTest {

    protected static final String PASSWORD = "Secret@123";
    protected static final BigDecimal TEST_DEFAULT_CREDIT_LIMIT = new BigDecimal("10000000.00");
    private static final AtomicLong PHONE_SEQUENCE = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    @Autowired protected MockMvc mockMvc;
    @Autowired protected ObjectMapper objectMapper;
    @Autowired protected UserRepository userRepository;
    @Autowired protected PumpLocationRepository pumpLocationRepository;
    @Autowired protected DispensaryUnitRepository duRepository;
    @Autowired protected NozzleRepository nozzleRepository;
    @Autowired protected UndergroundTankRepository tankRepository;
    @Autowired protected PumpShiftDefinitionRepository shiftDefinitionRepository;
    @Autowired protected PasswordEncoder passwordEncoder;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private ShiftRepository shiftRepository;

    private final Map<Long, Cookie> cookiesByUserId = new HashMap<>();
    private final String clientAddress = TestAddresses.randomPrivateAddress();

    protected record PumpSetup(PumpLocation pump, User owner, User admin, User manager, User operator,
                               User accountant, UndergroundTank tank, DispensaryUnit du, Nozzle nozzle,
                               PumpShiftDefinition allDayShift) {
        public Long pumpId() {
            return pump.getId();
        }
    }

    /**
     * A pump with staff, a petrol tank holding {@code stockLitres} (as a real delivery lot), price ₹100/L. New credit
     * clients start with a ₹1 crore limit, so tests that are not about limits can sell on credit.
     */
    protected PumpSetup createPumpWithStock(String stockLitres) throws Exception {
        User owner = saveUser(UserRole.OWNER, null);
        PumpLocation pump = pumpLocationRepository.save(PumpLocation.builder()
                .ownerId(owner.getId())
                .name("Pump " + shortId())
                .address("Test address")
                .maxDuCount(4)
                .defaultCreditLimit(TEST_DEFAULT_CREDIT_LIMIT)
                // Tests about other features close shifts directly; the blind count tests turn it back on.
                .blindCashCount(false)
                .build());
        User admin = saveUser(UserRole.ADMIN, pump.getId());
        User manager = saveUser(UserRole.MANAGER, pump.getId());
        User operator = saveUser(UserRole.OPERATOR, pump.getId());
        User accountant = saveUser(UserRole.ACCOUNTANT, pump.getId());

        UndergroundTank tank = tankRepository.save(UndergroundTank.builder()
                .pumpId(pump.getId())
                .tankIdentifier("T-" + shortId())
                .fuelType(FuelType.PETROL)
                .capacity(new BigDecimal("20000"))
                .currentStock(BigDecimal.ZERO)
                .dipTolerance(new BigDecimal("50"))
                .status(TankStatus.ACTIVE)
                .build());
        DispensaryUnit du = duRepository.save(DispensaryUnit.builder()
                .pumpId(pump.getId())
                .duNumber(1)
                .name("DU-" + shortId())
                .build());
        Nozzle nozzle = nozzleRepository.save(Nozzle.builder()
                .duId(du.getId())
                .nozzleNumber(1)
                .fuelType(FuelType.PETROL)
                .lastReading(new BigDecimal("1000.000"))
                .tankId(tank.getId())
                .build());
        PumpShiftDefinition allDay = shiftDefinitionRepository.save(PumpShiftDefinition.builder()
                .pumpId(pump.getId())
                .name("All day")
                .startTime(LocalTime.MIDNIGHT)
                .endTime(LocalTime.of(23, 59))
                .crossesMidnight(false)
                .isNightShift(false)
                .sortOrder(1)
                .effectiveFrom(TestDates.today().minusYears(1))
                .createdByUserId(owner.getId())
                .build());

        PumpSetup setup = new PumpSetup(pump, owner, admin, manager, operator, accountant, tank, du, nozzle, allDay);
        setFuelPrice(setup, "100.00");
        if (new BigDecimal(stockLitres).signum() > 0) {
            recordDelivery(setup, stockLitres, "90.00", TestDates.today().minusDays(1));
        }
        return setup;
    }

    /**
     * A closed shift of today in the all-day slot with no sales, for tests that close today: a day cannot be closed
     * while one of its slots has not ended and none of its shifts was closed.
     */
    protected void markTodaysShiftSlotWorked(PumpSetup setup) {
        shiftRepository.save(Shift.builder()
                .pumpId(setup.pumpId())
                .duId(setup.du().getId())
                .operatorId(setup.operator().getId())
                .openedByUserId(setup.manager().getId())
                .shiftDefinitionId(setup.allDayShift().getId())
                .shiftDate(TestDates.today())
                .actualStartTime(TestDates.now().minusMinutes(1))
                .actualEndTime(TestDates.now())
                .status(ShiftStatus.CLOSED_BALANCED)
                .cashCollected(BigDecimal.ZERO)
                .upiCollected(BigDecimal.ZERO)
                .cardCollected(BigDecimal.ZERO)
                .fleetCardCollected(BigDecimal.ZERO)
                .creditTotal(BigDecimal.ZERO)
                .totalAmountDue(BigDecimal.ZERO)
                .build());
    }

    protected void setFuelPrice(PumpSetup setup, String price) throws Exception {
        perform(post("/api/pumps/{pumpId}/fuel-prices", setup.pumpId()), setup.owner(),
                Map.of("fuelType", "PETROL", "pricePerUnit", new BigDecimal(price), "confirmed", true))
                .andExpect(status().is2xxSuccessful());
    }

    protected JsonNode recordDelivery(PumpSetup setup, String litres, String costPerLitre, LocalDate date) throws Exception {
        return json(perform(post("/api/inventory/{pumpId}/deliveries", setup.pumpId()), setup.owner(),
                Map.of("tankId", setup.tank().getId(),
                        "quantityDelivered", new BigDecimal(litres),
                        "costPricePerUnit", new BigDecimal(costPerLitre),
                        "deliveryDate", date.toString(),
                        "invoiceReference", "INV-" + shortId(),
                        "receiptCheck", receiptCheckReceiving(setup.pumpId(), setup.tank().getId(), litres)))
                .andExpect(status().is2xxSuccessful()));
    }

    /** A receipt check that finds exactly {@code litres} in the tank, with no sales while unloading. */
    protected Map<String, Object> receiptCheckReceiving(Long pumpId, Long tankId, String litres) {
        return receiptCheck(pumpId, tankId, "0", litres);
    }

    /** Dips before and after unloading, with every nozzle on the tank reading the same at both. */
    protected Map<String, Object> receiptCheck(Long pumpId, Long tankId, String dipBefore, String dipAfter) {
        List<Map<String, Object>> readings = nozzleRepository.findActiveTankNozzlesByPumpId(pumpId).stream()
                .filter(nozzle -> tankId.equals(nozzle.getTankId()))
                .map(nozzle -> Map.<String, Object>of("nozzleId", nozzle.getId(),
                        "readingBefore", nozzle.getLastReading(), "readingAfter", nozzle.getLastReading()))
                .toList();
        return Map.of("dipBeforeLitres", new BigDecimal(dipBefore), "dipAfterLitres", new BigDecimal(dipAfter),
                "nozzleReadings", readings);
    }

    protected ResultActions perform(MockHttpServletRequestBuilder request, User user) throws Exception {
        return mockMvc.perform(request.cookie(loginAs(user)));
    }

    protected ResultActions perform(MockHttpServletRequestBuilder request, User user, Object body) throws Exception {
        return mockMvc.perform(request.cookie(loginAs(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    /** Number of SQL statements Hibernate prepared while running the request. */
    protected long statementsRunBy(MockHttpServletRequestBuilder request, User user) throws Exception {
        perform(request, user);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        perform(request, user).andExpect(status().is2xxSuccessful());
        return statistics.getPrepareStatementCount();
    }

    protected JsonNode json(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return body.isEmpty() ? objectMapper.createObjectNode() : objectMapper.readTree(body);
    }

    protected Cookie loginAs(User user) throws Exception {
        Cookie cached = cookiesByUserId.get(user.getId());
        if (cached != null) {
            return cached;
        }
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(clientAddress);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"" + user.getPhoneNumber() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().is2xxSuccessful())
                .andReturn();
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        Cookie cookie = new Cookie(JwtCookieSupport.COOKIE_NAME,
                setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';')));
        cookiesByUserId.put(user.getId(), cookie);
        return cookie;
    }

    protected User saveUser(UserRole role, Long assignedPumpId) {
        String unique = shortId();
        return userRepository.save(User.builder()
                // The whole UUID: eight characters collided across the thousands of users the suite creates.
                .employeeId("EMP-" + UUID.randomUUID())
                .fullName(role + " " + unique)
                .phoneNumber(nextPhoneNumber())
                .passwordHash(passwordEncoder.encode(PASSWORD))
                .role(role)
                .status(UserStatus.ACTIVE)
                .assignedPumpId(assignedPumpId)
                .dateOfJoining(TestDates.today().minusYears(1))
                .dailyRate(new BigDecimal("800.00"))
                .build());
    }

    protected static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String nextPhoneNumber() {
        return Long.toString(6_000_000_000L + PHONE_SEQUENCE.incrementAndGet() % 3_999_999_999L);
    }
}
