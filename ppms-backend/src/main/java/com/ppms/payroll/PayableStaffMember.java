package com.ppms.payroll;

import com.ppms.user.UserRole;

/** A staff member the payroll picker offers; no phone or pay rates, which the picker does not show. */
public record PayableStaffMember(Long id, String fullName, UserRole role, boolean active, boolean movedToAnotherPump) {}
