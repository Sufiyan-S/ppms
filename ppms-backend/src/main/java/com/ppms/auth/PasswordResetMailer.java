package com.ppms.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Sends the reset email off the request thread, so a phone with an account answers as fast as one without and the
 * response time does not tell which phones are registered.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordResetMailer {

    private final JavaMailSender mailSender;

    @Value("${app.frontend-url}")
    private String frontendUrl;

    @Async
    public void sendResetEmail(Long userId, String email, String fullName, UUID token, int validHours) {
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setTo(email);
            mail.setSubject("PPMS — Password Reset Request");
            mail.setText(
                    "Hi " + fullName + ",\n\n" +
                    "You requested a password reset for your PPMS account.\n\n" +
                    "Click the link below to reset your password (valid for " + validHours + " hour):\n" +
                    frontendUrl + "/reset-password?token=" + token + "\n\n" +
                    "If you did not request this, you can safely ignore this email.\n\n" +
                    "— PPMS Team"
            );
            mailSender.send(mail);
        } catch (MailException e) {
            // The caller always gets the same generic answer, so a mail failure is only logged.
            log.error("Failed to send password reset email to userId={}", userId, e);
        }
    }
}
