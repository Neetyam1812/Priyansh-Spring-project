package com.smartportal.service;

import com.smartportal.model.Auction;
import com.smartportal.model.OtpToken;
import com.smartportal.model.Tender;
import com.smartportal.model.User;
import com.smartportal.repository.AuctionBidRepository;
import com.smartportal.repository.AuctionRepository;
import com.smartportal.repository.OtpTokenRepository;
import com.smartportal.repository.TenderBidRepository;
import com.smartportal.repository.TenderRepository;
import com.smartportal.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final EmailService emailService;
    private final OtpTokenRepository otpTokenRepository;
    private final AuctionRepository auctionRepository;
    private final AuctionBidRepository auctionBidRepository;
    private final TenderRepository tenderRepository;
    private final TenderBidRepository tenderBidRepository;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a");

    // Admin credentials from application.properties
    @Value("${app.admin.username}")
    private String adminUsername;

    @Value("${app.admin.password}")
    private String adminPassword;

    public AuthService(UserRepository userRepository, EmailService emailService,
                       OtpTokenRepository otpTokenRepository,
                       AuctionRepository auctionRepository,
                       AuctionBidRepository auctionBidRepository,
                       TenderRepository tenderRepository,
                       TenderBidRepository tenderBidRepository) {
        this.userRepository = userRepository;
        this.emailService = emailService;
        this.otpTokenRepository = otpTokenRepository;
        this.auctionRepository = auctionRepository;
        this.auctionBidRepository = auctionBidRepository;
        this.tenderRepository = tenderRepository;
        this.tenderBidRepository = tenderBidRepository;
    }

    // ── Login ──────────────────────────────────────────────────────────────────
    // H-4 FIX: lastLogin save failure no longer breaks login
    @Transactional
    public String login(String emailOrUsername, String password) {

        // Admin login — supports both plain text and BCrypt-hashed passwords
        if (adminUsername.equalsIgnoreCase(emailOrUsername)) {
            boolean match;
            // BUG-11 FIX: Support all BCrypt prefixes ($2a$, $2b$, $2y$)
            if (adminPassword.startsWith("$2a$") || adminPassword.startsWith("$2b$") || adminPassword.startsWith("$2y$")) {
                match = passwordEncoder.matches(password, adminPassword);
            } else {
                match = adminPassword.equals(password);
            }
            if (match) return "ADMIN";
        }

        Optional<User> optUser = userRepository.findByEmail(emailOrUsername);
        if (optUser.isEmpty())
            return null;

        User user = optUser.get();
        if (!passwordEncoder.matches(password, user.getPassword()))
            return null;
        if (!user.isActive())
            return "BLOCKED";

        // H-4 FIX: Update last login — failure is non-fatal so valid credentials still work
        try {
            user.setLastLogin(LocalDateTime.now());
            userRepository.save(user);
        } catch (Exception e) {
            log.warn("Failed to update lastLogin for {}: {}", user.getEmail(), e.getMessage());
        }

        // Send login alert email (non-blocking — failure won't break login)
        try {
            String time = LocalDateTime.now().format(DISPLAY_FMT);
            emailService.sendLoginEmail(user.getEmail(), user.getName(), time);
        } catch (Exception ignored) {
        }

        return user.getRole();
    }

    // ── Signup ─────────────────────────────────────────────────────────────────
    @Transactional
    public String signup(User user) {

        if (userRepository.findByEmail(user.getEmail()).isPresent())
            return "EMAIL_EXISTS";
        if (userRepository.findByMobile(user.getMobile()).isPresent())
            return "MOBILE_EXISTS";

        user.setPassword(passwordEncoder.encode(user.getPassword()));
        user.setActive(true);
        user.setCreatedAt(LocalDateTime.now());
        userRepository.save(user);

        // Send welcome email
        try {
            emailService.sendSignupEmail(user.getEmail(), user.getName(), user.getRole());
        } catch (Exception e) {
            log.warn("Failed to send welcome email to {}: {}", user.getEmail(), e.getMessage());
        }

        return "SUCCESS";
    }

    // ── Get User By Email ──────────────────────────────────────────────────────
    public Optional<User> getUserByEmail(String email) {
        return userRepository.findByEmail(email);
    }

    // ── Forgot Password: generate and email OTP ────────────────────────────────
    // Returns: "NOT_FOUND" | "EMAIL_FAILED" | "SUCCESS"
    @Transactional
    public String generateAndSendOtp(String email) {
        Optional<User> optUser = userRepository.findByEmail(email);
        if (optUser.isEmpty())
            return "NOT_FOUND";

        User user = optUser.get();
        String otp = String.format("%06d", new SecureRandom().nextInt(1_000_000));

        // M-3 FIX: Send email FIRST — only replace old OTP if email succeeds
        // This prevents DoS where rapid requests destroy a legitimate user's pending OTP
        try {
            emailService.sendOtpEmail(email, user.getName(), otp);
        } catch (Exception e) {
            log.error("[OTP EMAIL ERROR] {}", e.getMessage());
            return "EMAIL_FAILED";
        }

        // Email sent successfully — now replace any previous OTP with the new one
        otpTokenRepository.deleteByEmail(email);
        OtpToken token = new OtpToken(email, otp, LocalDateTime.now().plusMinutes(10));
        otpTokenRepository.save(token);

        return "SUCCESS";
    }

    // ── Verify OTP ─────────────────────────────────────────────────────────────
    // M-1 FIX: Track attempts to prevent brute-force attacks on the 6-digit OTP
    @Transactional
    public String verifyOtp(String email, String enteredOtp) {
        Optional<OtpToken> optToken = otpTokenRepository.findByEmail(email);
        if (optToken.isEmpty())
            return "NOT_FOUND";

        OtpToken token = optToken.get();
        if (token.isExpired()) {
            otpTokenRepository.deleteByEmail(email);
            return "EXPIRED";
        }

        // M-1 FIX: Lock out after MAX_ATTEMPTS failed tries
        if (token.isMaxAttemptsReached()) {
            otpTokenRepository.deleteByEmail(email);
            return "MAX_ATTEMPTS";
        }

        // M-1 FIX: Constant-time comparison prevents timing attacks on OTP
        byte[] a = token.getOtp().getBytes(StandardCharsets.UTF_8);
        byte[] b = enteredOtp.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(a, b)) {
            token.setAttempts(token.getAttempts() + 1);
            otpTokenRepository.save(token);
            if (token.isMaxAttemptsReached()) {
                otpTokenRepository.deleteByEmail(email);
                return "MAX_ATTEMPTS";
            }
            return "INVALID";
        }

        otpTokenRepository.deleteByEmail(email); // consume OTP
        return "SUCCESS";
    }

    // ── Reset Password ───────────────────────────────────────────────────────
    @Transactional
    public String resetPassword(String email, String newPassword) {
        // L-3 FIX: validate password length in service layer
        if (newPassword == null || newPassword.length() < 6)
            return "TOO_SHORT";
        Optional<User> optUser = userRepository.findByEmail(email);
        if (optUser.isEmpty())
            return "NOT_FOUND";
        User user = optUser.get();
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        return "SUCCESS";
    }

    // ── Delete Account ────────────────────────────────────────────────────────
    // Deletes a non-admin user and cleans up all related data
    @Transactional
    public String deleteAccount(String email, String password) {
        if (email == null) return "NOT_FOUND";

        // Block admin deletion
        if (adminUsername.equalsIgnoreCase(email)) {
            return "ADMIN_BLOCKED";
        }

        Optional<User> optUser = userRepository.findByEmail(email);
        if (optUser.isEmpty()) return "NOT_FOUND";

        User user = optUser.get();

        // Verify password before deletion
        if (!passwordEncoder.matches(password, user.getPassword())) {
            return "WRONG_PASSWORD";
        }

        // Block ADMIN role users from deleting themselves
        if ("ADMIN".equalsIgnoreCase(user.getRole())) {
            return "ADMIN_BLOCKED";
        }

        Long userId = user.getId();

        // 1. Delete auction bids placed by this user
        auctionBidRepository.deleteByBidderId(userId);

        // 2. Delete tender bids placed by this user
        tenderBidRepository.deleteByCompanyId(userId);

        // 3. Nullify winner references on auctions/tenders where this user won
        for (Auction a : auctionRepository.findAll()) {
            if (a.getWinner() != null && a.getWinner().getId().equals(userId)) {
                a.setWinner(null);
                auctionRepository.save(a);
            }
        }
        for (Tender t : tenderRepository.findAll()) {
            if (t.getWinner() != null && t.getWinner().getId().equals(userId)) {
                t.setWinner(null);
                tenderRepository.save(t);
            }
        }

        // 4. Delete auctions created by this user (CascadeType.ALL handles bids)
        List<Auction> createdAuctions = auctionRepository.findByCreatedBy(user);
        auctionRepository.deleteAll(createdAuctions);

        // 5. Delete tenders created by this user (CascadeType.ALL handles bids)
        List<Tender> createdTenders = tenderRepository.findByCreatedBy(user);
        tenderRepository.deleteAll(createdTenders);

        // 6. Delete OTP tokens
        otpTokenRepository.deleteByEmail(email);

        // 7. Finally, delete the user
        userRepository.delete(user);

        log.info("Account deleted for user: {} (ID: {})", email, userId);
        return "SUCCESS";
    }
}