package com.ppms.superadmin;

import com.ppms.auth.PasswordPolicy;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import com.ppms.user.UserRole;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SuperAdminSeederTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final SuperAdminSeeder seeder = new SuperAdminSeeder(userRepository, new BCryptPasswordEncoder(4));

    @Test
    void seededSuperAdminMustChangeThePasswordAtFirstLogin() {
        configure("Strong@Admin1", "prod");

        seeder.run(null);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(UserRole.SUPER_ADMIN);
        assertThat(saved.getValue().isMustChangePassword()).isTrue();
    }

    @Test
    void passwordThatBreaksThePolicyStopsStartup() {
        configure("password123", "prod");

        assertThatThrownBy(() -> seeder.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUPER_ADMIN_PASSWORD")
                .hasMessageContaining(PasswordPolicy.MESSAGE)
                .hasMessageNotContaining("password123");
        verify(userRepository, never()).save(any());
    }

    private void configure(String password, String profile) {
        when(userRepository.countByRole(UserRole.SUPER_ADMIN)).thenReturn(0L);
        ReflectionTestUtils.setField(seeder, "adminPhone", "8888888888");
        ReflectionTestUtils.setField(seeder, "adminPassword", password);
        ReflectionTestUtils.setField(seeder, "activeProfile", profile);
    }
}
