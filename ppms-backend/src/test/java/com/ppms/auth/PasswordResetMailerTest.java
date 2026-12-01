package com.ppms.auth;

import com.ppms.common.config.AsyncConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@SpringJUnitConfig(PasswordResetMailerTest.Config.class)
@TestPropertySource(properties = "app.frontend-url=https://pump.example")
class PasswordResetMailerTest {

    private static final CountDownLatch MAIL_SERVER_ANSWERS = new CountDownLatch(1);

    @Configuration
    @Import({AsyncConfig.class, PasswordResetMailer.class})
    static class Config {

        @Bean
        JavaMailSender slowMailSender() {
            JavaMailSender sender = mock(JavaMailSender.class);
            doAnswer(invocation -> MAIL_SERVER_ANSWERS.await(10, TimeUnit.SECONDS))
                    .when(sender).send(any(SimpleMailMessage.class));
            return sender;
        }

        @Bean
        ThreadPoolTaskExecutor taskExecutor() {
            return new ThreadPoolTaskExecutor();
        }
    }

    @Autowired private PasswordResetMailer mailer;
    @Autowired private JavaMailSender mailSender;

    @Test
    void resetRequestDoesNotWaitForTheMailServer() throws Exception {
        CompletableFuture<Void> request = CompletableFuture.runAsync(() ->
                mailer.sendResetEmail(1L, "owner@example.com", "Owner", UUID.randomUUID(), 1));

        request.get(2, TimeUnit.SECONDS);
        assertThat(MAIL_SERVER_ANSWERS.getCount()).isEqualTo(1);
        MAIL_SERVER_ANSWERS.countDown();
        verify(mailSender, timeout(5000)).send(any(SimpleMailMessage.class));
    }
}
