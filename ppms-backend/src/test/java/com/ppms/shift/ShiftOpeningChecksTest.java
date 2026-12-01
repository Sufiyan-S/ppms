package com.ppms.shift;

import com.ppms.common.exception.BusinessException;
import com.ppms.pump.CurrentShiftWindow;
import com.ppms.pump.DispensaryUnit;
import com.ppms.pump.PumpClosure;
import com.ppms.pump.PumpClosureRepository;
import com.ppms.pump.PumpShiftDefinition;
import com.ppms.pump.PumpShiftDefinitionService;
import com.ppms.user.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShiftOpeningChecksTest {

    private static final long PUMP_ID = 4L;
    private static final LocalDate NIGHT_SHIFT_DATE = LocalDate.of(2026, 11, 29);

    @Mock private PumpClosureRepository pumpClosureRepository;
    @Mock private PumpShiftDefinitionService shiftDefinitionService;
    @Mock private ShiftRepository shiftRepository;
    @Mock private ShiftOperatorRepository shiftOperatorRepository;
    @InjectMocks private ShiftLifecycleSupportService lifecycleSupportService;

    private final DispensaryUnit du = DispensaryUnit.builder().id(5L).pumpId(PUMP_ID).name("DU-1").build();
    private final User operator = User.builder().id(8L).fullName("Ravi").build();

    @Test
    void shiftBelongingToAClosedBusinessDateIsRefusedEvenWhenTodayIsOpen() {
        when(shiftDefinitionService.windowForOpening(eq(PUMP_ID), any(), any()))
                .thenReturn(new CurrentShiftWindow(PumpShiftDefinition.builder().isNightShift(false).build(), NIGHT_SHIFT_DATE));
        when(pumpClosureRepository.findByPumpIdAndClosureDate(PUMP_ID, NIGHT_SHIFT_DATE))
                .thenReturn(Optional.of(PumpClosure.builder().pumpId(PUMP_ID).closureDate(NIGHT_SHIFT_DATE).reason("Diwali").build()));

        assertThatThrownBy(() -> lifecycleSupportService.validateShiftCanOpen(du, List.of(), operator, new OpenShiftRequest()))
                .isInstanceOfSatisfying(BusinessException.class,
                        refusal -> assertThat(refusal.getCode()).isEqualTo("PUMP_CLOSED_TODAY"));
    }
}
