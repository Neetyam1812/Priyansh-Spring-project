package com.smartportal.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * BUG-07 FIX: Startup validation bean.
 * Warns clearly when insecure defaults are detected for admin credentials or SMTP config.
 * Does NOT crash the app — uses safe defaults from application.properties fallback values.
 */
@Component
public class StartupValidationConfig implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupValidationConfig.class);

    @Value("${app.admin.username}")
    private String adminUsername;

    @Value("${app.admin.password}")
    private String adminPassword;

    @Value("${spring.mail.username}")
    private String smtpUsername;

    @Value("${spring.mail.password}")
    private String smtpPassword;

    @Override
    public void run(ApplicationArguments args) {
        log.info("=== SmartPortal Startup Validation ===");

        if ("admin".equalsIgnoreCase(adminUsername)) {
            log.warn("⚠️  [CONFIG] ADMIN_USERNAME is using the insecure default 'admin'. "
                    + "Set environment variable ADMIN_USERNAME for production.");
        } else {
            log.info("✅ Admin username is configured.");
        }

        if ("Admin@2024".equals(adminPassword)) {
            log.warn("⚠️  [CONFIG] ADMIN_PASSWORD is using the default value. "
                    + "Set environment variable ADMIN_PASSWORD for production.");
        } else {
            log.info("✅ Admin password is configured.");
        }

        if (smtpUsername == null || smtpUsername.isBlank()) {
            log.warn("⚠️  [CONFIG] SMTP_USERNAME is not set. "
                    + "Email notifications will fail. Set environment variable SMTP_USERNAME.");
        } else {
            log.info("✅ SMTP username is configured: {}", smtpUsername);
        }

        if (smtpPassword == null || smtpPassword.isBlank()) {
            log.warn("⚠️  [CONFIG] SMTP_PASSWORD is not set. "
                    + "Email notifications will fail. Set environment variable SMTP_PASSWORD.");
        } else {
            log.info("✅ SMTP password is configured.");
        }

        log.info("=== Startup Validation Complete ===");
    }
}