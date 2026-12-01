package com.ppms.auth;

import com.ppms.common.exception.BusinessException;
import com.ppms.common.exception.ErrorCodes;
import com.ppms.common.time.BusinessClock;
import com.ppms.user.User;
import com.ppms.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Tokens expire after one hour and work once. Only the SHA-256 hash of a token is stored; the raw
 * token exists only in the email. A successful reset signs out every existing session.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final int TOKEN_EXPIRY_HOURS = 1;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordResetMailer passwordResetMailer;
    private final PasswordEncoder passwordEncoder;
    private final BusinessClock businessClock;

    // Not transactional on purpose: the token is committed by save() before the email goes out,
    // so a link is never sent for a token that was rolled back.
    public void sendResetLink(String phoneNumber) {
        userRepository.findByPhoneNumber(phoneNumber).ifPresent(user -> {
            if (user.getEmail() == null || user.getEmail().isBlank()) {
                log.warn("Password reset requested for phone={} but no email is configured for userId={}",
                        PhoneNumberMasking.mask(phoneNumber), user.getId());
                return;
            }

            UUID rawToken = UUID.randomUUID();
            PasswordResetToken resetToken = tokenRepository.save(PasswordResetToken.builder()
                    .userId(user.getId())
                    .tokenHash(TokenHashing.sha256Hex(rawToken.toString()))
                    .expiresAt(businessClock.now().plusHours(TOKEN_EXPIRY_HOURS))
                    .build());
            log.info("Password reset token created for userId={}, tokenId={}", user.getId(), resetToken.getId());

            passwordResetMailer.sendResetEmail(user.getId(), user.getEmail(), user.getFullName(), rawToken,
                    TOKEN_EXPIRY_HOURS);
        });
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        UUID tokenUuid;
        try {
            tokenUuid = UUID.fromString(token);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCodes.RESET_TOKEN_INVALID_FORMAT, Map.of(), "Invalid reset token format.");
        }

        PasswordResetToken resetToken = tokenRepository.findByTokenHashForUpdate(TokenHashing.sha256Hex(tokenUuid.toString()))
                .orElseThrow(() -> new BusinessException(ErrorCodes.RESET_LINK_INVALID_OR_EXPIRED, Map.of(),
                        "Invalid or expired password reset link."));

        if (resetToken.getUsedAt() != null) {
            throw new BusinessException(ErrorCodes.RESET_LINK_ALREADY_USED, Map.of(),
                    "This password reset link has already been used. Please request a new one.");
        }
        if (businessClock.now().isAfter(resetToken.getExpiresAt())) {
            throw new BusinessException(ErrorCodes.RESET_LINK_EXPIRED, Map.of(),
                    "This password reset link has expired. Please request a new one.");
        }

        User user = userRepository.findByIdForUpdate(resetToken.getUserId())
                .orElseThrow(() -> new BusinessException(ErrorCodes.RESET_LINK_USER_NOT_FOUND, Map.of(),
                        "User not found for this reset token."));

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setTokenVersion(user.getTokenVersion() + 1);
        user.setMustChangePassword(false);
        userRepository.save(user);

        resetToken.setUsedAt(businessClock.now());
        tokenRepository.save(resetToken);
        tokenRepository.markAllUnusedAsUsed(user.getId(), businessClock.now());

        log.info("Password reset completed for userId={}, tokenId={}", user.getId(), resetToken.getId());
    }
}
