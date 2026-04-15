package com.smartportal.controller;

import com.smartportal.model.User;
import com.smartportal.service.AuthService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.time.LocalDateTime;
import java.util.List;

@Controller
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    // ── Login GET ──────────────────────────────────────
    @GetMapping("/login")
    public String showLogin() {
        return "login";
    }
    
    @Value("${app.admin.username}")
    private String adminUsername;

    // ── Login POST ─────────────────────────────────────
    @PostMapping("/login")
    public String processLogin(@RequestParam String email,
            @RequestParam String password,
            HttpSession session,
            RedirectAttributes ra) {

        String role = authService.login(email, password);

        if (role == null) {
            ra.addFlashAttribute("error", "❌ Invalid email or password. Please try again.");
            return "redirect:/login";
        }
        if ("BLOCKED".equals(role)) {
            ra.addFlashAttribute("error", "🚫 Your account has been blocked. Contact admin.");
            return "redirect:/login";
        }

        session.setAttribute("loggedInUser", email);
        session.setAttribute("userRole", role);

        // BUG-02 FIX: Use configured adminUsername, not hardcoded "admin"
        if (!adminUsername.equalsIgnoreCase(email)) {
            authService.getUserByEmail(email)
                    .ifPresent(u -> session.setAttribute("userName", u.getName()));
        } else {
            session.setAttribute("userName", "Admin");
        }

        switch (role) {
            case "ADMIN":    return "redirect:/admin/dashboard";
            case "GOVERNMENT": return "redirect:/government/dashboard";
            case "COMPANY":  return "redirect:/company/dashboard";
            case "USER":     return "redirect:/user/dashboard";
            default:
                session.invalidate();
                return "redirect:/login?error=Unknown+role";
        }
    }

    // ── Signup GET ─────────────────────────────────────
    @GetMapping("/signup")
    public String showSignup(Model model) {
        model.addAttribute("user", new User());
        return "signup";
    }

    // ── Signup POST ────────────────────────────────────
    @PostMapping("/signup")
    public String processSignup(@Valid @ModelAttribute User user,
            BindingResult bindingResult,
            @RequestParam String role,
            RedirectAttributes ra) {

        // BUG-05 FIX: Server-side validation — skip password check since it'll be hashed
        if (bindingResult.hasFieldErrors("name") || bindingResult.hasFieldErrors("email")
                || bindingResult.hasFieldErrors("mobile")) {
            StringBuilder errors = new StringBuilder();
            bindingResult.getFieldErrors().forEach(e -> {
                if (!"password".equals(e.getField()) && !"role".equals(e.getField())) {
                    errors.append(e.getDefaultMessage()).append(" ");
                }
            });
            if (errors.length() > 0) {
                ra.addFlashAttribute("error", "❌ " + errors.toString().trim());
                return "redirect:/signup";
            }
        }

        List<String> allowedRoles = List.of("USER", "GOVERNMENT", "COMPANY");
        if (!allowedRoles.contains(role.toUpperCase())) {
            ra.addFlashAttribute("error", "Invalid role selected.");
            return "redirect:/signup";
        }

        user.setRole(role.toUpperCase());

        if ("USER".equalsIgnoreCase(role)) {
            user.setOrganisation(null);
        }

        if (("GOVERNMENT".equals(user.getRole()) || "COMPANY".equals(user.getRole()))
                && (user.getOrganisation() == null || user.getOrganisation().isBlank())) {
            ra.addFlashAttribute("error",
                    "Organisation name is required for Government and Company accounts.");
            return "redirect:/signup";
        }

        String result = authService.signup(user);

        switch (result) {
            case "EMAIL_EXISTS":
                ra.addFlashAttribute("error", "An account with this email already exists.");
                return "redirect:/signup";
            case "MOBILE_EXISTS":
                ra.addFlashAttribute("error", "An account with this mobile number already exists.");
                return "redirect:/signup";
            default:
                ra.addFlashAttribute("success", "✅ Account created! Please login.");
                return "redirect:/login";
        }
    }

    // ── Logout (POST — preferred, CSRF-safe) ─────────────────────────────
    @PostMapping("/logout")
    public String logoutPost(HttpSession session, RedirectAttributes ra) {
        session.invalidate();
        ra.addFlashAttribute("success", "Logged out successfully.");
        return "redirect:/login";
    }

    // ── Logout (GET — fallback for sidebar links) ─────────────────────────
    // Kept so existing <a href="/logout"> links don't break.
    // Ideally sidebar links should be converted to POST forms over time.
    @GetMapping("/logout")
    public String logoutGet(HttpSession session, RedirectAttributes ra) {
        session.invalidate();
        ra.addFlashAttribute("success", "Logged out successfully.");
        return "redirect:/login";
    }

    // ══════════════════════════════════════════════════
    // FORGOT PASSWORD — OTP FLOW
    // ══════════════════════════════════════════════════

    // Step 1: Show email input form
    @GetMapping("/forgot-password")
    public String showForgotPassword() {
        return "forgot_password";
    }

    // Step 1 POST: Look up user, generate OTP, send to email
    @PostMapping("/forgot-password")
    public String processForgotPassword(@RequestParam String email,
            HttpSession session,
            RedirectAttributes ra) {
        String result = authService.generateAndSendOtp(email);
        switch (result) {
            case "NOT_FOUND":
                ra.addFlashAttribute("error",
                        "❌ No account found with that email address. Please check and try again.");
                return "redirect:/forgot-password";
            case "EMAIL_FAILED":
                ra.addFlashAttribute("error",
                        "⚠️ Could not send OTP email. Please check that a valid Gmail App Password "
                                + "is set in application.properties (spring.mail.password).");
                return "redirect:/forgot-password";
            default: // SUCCESS
                session.setAttribute("otpEmail", email);
                ra.addFlashAttribute("success",
                        "✅ A 6-digit OTP has been sent to " + email + ". Check your inbox (and spam folder).");
                return "redirect:/verify-otp";
        }
    }

    // Step 2: Show OTP entry form
    @GetMapping("/verify-otp")
    public String showVerifyOtp(HttpSession session, RedirectAttributes ra) {
        if (session.getAttribute("otpEmail") == null) {
            ra.addFlashAttribute("error", "Session expired. Please start again.");
            return "redirect:/forgot-password";
        }
        return "verify_otp";
    }

    // Step 2 POST: Verify OTP
    @PostMapping("/verify-otp")
    public String processVerifyOtp(@RequestParam String otp,
            HttpSession session,
            RedirectAttributes ra) {
        String email = (String) session.getAttribute("otpEmail");
        if (email == null) {
            ra.addFlashAttribute("error", "Session expired. Please start again.");
            return "redirect:/forgot-password";
        }

        String result = authService.verifyOtp(email, otp.trim());
        switch (result) {
            case "EXPIRED":
                ra.addFlashAttribute("error", "⏱️ OTP has expired. Please request a new one.");
                session.removeAttribute("otpEmail");
                return "redirect:/forgot-password";
            case "INVALID":
                ra.addFlashAttribute("error", "❌ Incorrect OTP. Please try again.");
                return "redirect:/verify-otp";
            case "MAX_ATTEMPTS":
                // M-1 FIX: User-facing feedback when OTP brute-force threshold is reached
                ra.addFlashAttribute("error", "🚫 Too many incorrect attempts. Please request a new OTP.");
                session.removeAttribute("otpEmail");
                return "redirect:/forgot-password";
            case "NOT_FOUND":
                ra.addFlashAttribute("error", "Session expired. Please start again.");
                return "redirect:/forgot-password";
            default: // SUCCESS
                // OTP verified — allow access to reset-password
                // C-4 FIX: Add 5-minute expiry to prevent indefinite session reuse
                session.setAttribute("resetEmail", email);
                session.setAttribute("resetExpiresAt", LocalDateTime.now().plusMinutes(5));
                session.removeAttribute("otpEmail");
                return "redirect:/reset-password";
        }
    }

    // Step 3: Show new-password form
    @GetMapping("/reset-password")
    public String showResetPassword(HttpSession session, Model model, RedirectAttributes ra) {
        String email = (String) session.getAttribute("resetEmail");
        if (email == null) {
            ra.addFlashAttribute("error", "Session expired. Please verify your OTP again.");
            return "redirect:/forgot-password";
        }
        // C-4 FIX: Check if reset session has expired (5-minute window)
        LocalDateTime expiresAt = (LocalDateTime) session.getAttribute("resetExpiresAt");
        if (expiresAt == null || LocalDateTime.now().isAfter(expiresAt)) {
            session.removeAttribute("resetEmail");
            session.removeAttribute("resetExpiresAt");
            ra.addFlashAttribute("error", "⏱️ Reset session expired. Please verify your OTP again.");
            return "redirect:/forgot-password";
        }
        model.addAttribute("verifiedEmail", email);
        return "reset_password";
    }

    // Step 3 POST: Save new password
    @PostMapping("/reset-password")
    public String processResetPassword(@RequestParam String email,
            @RequestParam String newPassword,
            @RequestParam String confirmPassword,
            HttpSession session,
            RedirectAttributes ra) {
        String sessionEmail = (String) session.getAttribute("resetEmail");
        if (sessionEmail == null || !sessionEmail.equals(email)) {
            ra.addFlashAttribute("error", "Session expired. Please start over.");
            return "redirect:/forgot-password";
        }
        // C-4 FIX: Check reset session expiry on POST as well
        LocalDateTime expiresAt = (LocalDateTime) session.getAttribute("resetExpiresAt");
        if (expiresAt == null || LocalDateTime.now().isAfter(expiresAt)) {
            session.removeAttribute("resetEmail");
            session.removeAttribute("resetExpiresAt");
            ra.addFlashAttribute("error", "⏱️ Reset session expired. Please verify your OTP again.");
            return "redirect:/forgot-password";
        }
        if (!newPassword.equals(confirmPassword)) {
            ra.addFlashAttribute("error", "❌ Passwords do not match.");
            return "redirect:/reset-password";
        }
        String result = authService.resetPassword(email, newPassword);
        switch (result) {
            case "TOO_SHORT":
                ra.addFlashAttribute("error", "❌ Password must be at least 6 characters.");
                return "redirect:/reset-password";
            case "NOT_FOUND":
                ra.addFlashAttribute("error", "❌ Account not found.");
                return "redirect:/forgot-password";
            default: // SUCCESS
                session.removeAttribute("resetEmail");
                session.removeAttribute("resetExpiresAt");
                ra.addFlashAttribute("success",
                        "✅ Password reset successfully! Please login with your new password.");
                return "redirect:/login";
        }
    }
}