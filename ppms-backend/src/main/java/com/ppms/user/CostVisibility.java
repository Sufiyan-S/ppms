package com.ppms.user;

import com.ppms.common.dto.PagedResponse;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Purchase cost, and the profit worked out from it, is shown only to the owner, admins and the platform super admin.
 * Other roles get the same responses with those fields left empty.
 */
public final class CostVisibility {

    private static final Set<UserRole> ROLES_THAT_SEE_COST = EnumSet.of(UserRole.SUPER_ADMIN, UserRole.OWNER, UserRole.ADMIN);

    private CostVisibility() {
    }

    public static boolean canSeeCost(User user) {
        return user != null && ROLES_THAT_SEE_COST.contains(user.getRole());
    }

    public static <T> T hideCostUnlessAllowed(User viewer, T response, UnaryOperator<T> withoutCost) {
        return canSeeCost(viewer) ? response : withoutCost.apply(response);
    }

    public static <T> List<T> hideCostInListUnlessAllowed(User viewer, List<T> responses, UnaryOperator<T> withoutCost) {
        return canSeeCost(viewer) ? responses : responses.stream().map(withoutCost).toList();
    }

    public static <T> PagedResponse<T> hideCostInPageUnlessAllowed(User viewer, PagedResponse<T> page, UnaryOperator<T> withoutCost) {
        return canSeeCost(viewer) ? page : page.map(withoutCost);
    }
}
