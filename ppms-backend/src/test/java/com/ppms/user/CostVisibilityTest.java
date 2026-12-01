package com.ppms.user;

import com.ppms.common.dto.PagedResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CostVisibilityTest {

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"SUPER_ADMIN", "OWNER", "ADMIN"})
    void ownerAdminAndSuperAdminSeeCost(UserRole role) {
        assertThat(CostVisibility.canSeeCost(userWithRole(role))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"MANAGER", "OPERATOR", "ACCOUNTANT"})
    void otherRolesDoNotSeeCost(UserRole role) {
        assertThat(CostVisibility.canSeeCost(userWithRole(role))).isFalse();
    }

    @Test
    void missingUserDoesNotSeeCost() {
        assertThat(CostVisibility.canSeeCost(null)).isFalse();
    }

    @Test
    void responseKeepsCostForOwnerAndLosesItForManager() {
        assertThat(CostVisibility.hideCostUnlessAllowed(userWithRole(UserRole.OWNER), "cost", ignored -> "hidden"))
                .isEqualTo("cost");
        assertThat(CostVisibility.hideCostUnlessAllowed(userWithRole(UserRole.MANAGER), "cost", ignored -> "hidden"))
                .isEqualTo("hidden");
    }

    @Test
    void everyItemOfAListLosesCostForManager() {
        assertThat(CostVisibility.hideCostInListUnlessAllowed(userWithRole(UserRole.MANAGER), List.of("a", "b"),
                item -> item + "-hidden")).containsExactly("a-hidden", "b-hidden");
        assertThat(CostVisibility.hideCostInListUnlessAllowed(userWithRole(UserRole.ADMIN), List.of("a", "b"),
                item -> item + "-hidden")).containsExactly("a", "b");
    }

    @Test
    void pageKeepsItsPagingWhenItsItemsLoseCost() {
        PagedResponse<String> page = new PagedResponse<>(List.of("a"), 2, 10, 21, 3, false, true);

        PagedResponse<String> shown = CostVisibility.hideCostInPageUnlessAllowed(userWithRole(UserRole.OPERATOR), page,
                item -> item + "-hidden");

        assertThat(shown).isEqualTo(new PagedResponse<>(List.of("a-hidden"), 2, 10, 21, 3, false, true));
    }

    private static User userWithRole(UserRole role) {
        return User.builder().role(role).build();
    }
}
