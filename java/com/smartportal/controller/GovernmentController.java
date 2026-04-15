package com.smartportal.controller;

import com.smartportal.model.*;
import com.smartportal.repository.UserRepository;
import com.smartportal.service.AuctionService;
import com.smartportal.service.TenderService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.smartportal.service.AuthService;

import java.io.IOException;

@Controller
@RequestMapping("/government")
public class GovernmentController {

    private final AuctionService auctionService;
    private final TenderService tenderService;
    private final UserRepository userRepository;
    private final com.smartportal.util.FileUploadHelper fileUploadHelper;
    private final AuthService authService;

    public GovernmentController(AuctionService auctionService,
            TenderService tenderService,
            UserRepository userRepository,
            com.smartportal.util.FileUploadHelper fileUploadHelper,
            AuthService authService) {
        this.auctionService = auctionService;
        this.tenderService = tenderService;
        this.userRepository = userRepository;
        this.fileUploadHelper = fileUploadHelper;
        this.authService = authService;
    }

    // ── Session helper ─────────────────────────────────
    private User getLoggedInUser(HttpSession session) {
        String email = (String) session.getAttribute("loggedInUser");
        if (email == null)
            return null;
        return userRepository.findByEmail(email).orElse(null);
    }

    private void addMeta(Model model, HttpSession session) {
        User user = getLoggedInUser(session);
        if (user != null) {
            model.addAttribute("govName", user.getName());
            model.addAttribute("govOrg", user.getOrganisation());
            model.addAttribute("govUser", user);
        }
    }

    // ── Guard: redirect if not GOVERNMENT ──────────────
    private boolean isNotGovt(HttpSession session) {
        String role = (String) session.getAttribute("userRole");
        return !"GOVERNMENT".equals(role);
    }

    // ══════════════════════════════════════════════════
    // DASHBOARD
    // ══════════════════════════════════════════════════
    @GetMapping({ "/", "/dashboard" })
    public String dashboard(Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";

        model.addAttribute("myAuctions",
                auctionService.getByCreatedBy(user));
        model.addAttribute("myTenders",
                tenderService.getByCreatedBy(user));
        model.addAttribute("openAuctions",
                auctionService.getOpenByUser(user).size());
        model.addAttribute("closedAuctions",
                auctionService.getClosedByUser(user).size());
        model.addAttribute("openTenders",
                tenderService.getOpenByUser(user).size());
        model.addAttribute("closedTenders",
                tenderService.getClosedByUser(user).size());

        return "government/dashboard";
    }

    // ══════════════════════════════════════════════════
    // AUCTION MANAGEMENT
    // ══════════════════════════════════════════════════
    @GetMapping("/auctions")
    public String myAuctions(Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        // BUG-1 FIX: Government sees ALL auctions on the platform (not just their own)
        model.addAttribute("auctions", auctionService.getAll());
        return "government/list_auction";
    }

    @GetMapping("/auction/create")
    public String createAuctionForm(Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("auction", new Auction());
        return "government/create_auction";
    }

    @PostMapping("/auction/save")
    public String saveAuction(@ModelAttribute Auction auction,
            @RequestParam(value = "imageFile", required = false) MultipartFile file,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotGovt(session))
            return "redirect:/login";

        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        auction.setCreatedBy(user);

        // Image upload (path-traversal safe via FileUploadHelper)
        if (file != null && !file.isEmpty()) {
            try {
                String fileName = fileUploadHelper.saveImage(file);
                auction.setPhoto(fileName);
            } catch (IllegalArgumentException e) {
                ra.addFlashAttribute("error", "❌ " + e.getMessage());
                return "redirect:/government/auction/create";
            } catch (java.io.IOException e) {
                ra.addFlashAttribute("error", "❌ File upload failed: " + e.getMessage());
                return "redirect:/government/auction/create";
            }
        } else if (auction.getId() != null) {
            Auction existing = auctionService.getById(auction.getId());
            if (existing != null)
                auction.setPhoto(existing.getPhoto());
        }

        if (auction.getDurationMinutes() != null
                && auction.getDurationMinutes() < 30) {
            ra.addFlashAttribute("error",
                    "Auction duration must be at least 30 minutes.");
            return "redirect:/government/auction/create";
        }

        try {
            auctionService.save(auction);
            ra.addFlashAttribute("success", "Auction published successfully!");
        } catch (IllegalStateException | IllegalArgumentException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/government/auctions";
    }

    @GetMapping("/auction/edit/{id}")
    public String editAuction(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null)
            return "redirect:/government/auctions";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (auction.getCreatedBy() == null ||
                !auction.getCreatedBy().getId().equals(user.getId())) {
            return "redirect:/government/auctions";
        }
        if (auction.isStarted()) {
            ra.addFlashAttribute("error", "❌ Cannot edit an auction that has already started.");
            return "redirect:/government/auctions";
        }
        model.addAttribute("auction", auction);
        return "government/update_auction";
    }

    @PostMapping("/auction/delete/{id}")
    public String deleteAuction(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotGovt(session))
            return "redirect:/login";
        Auction auction = auctionService.getById(id);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (auction != null && auction.getCreatedBy() != null &&
                auction.getCreatedBy().getId().equals(user.getId())) {
            String result = auctionService.deleteIfNotStarted(id);
            if ("SUCCESS".equals(result)) {
                ra.addFlashAttribute("success", "Auction deleted.");
            } else if ("ALREADY_STARTED".equals(result)) {
                ra.addFlashAttribute("error", "❌ Cannot delete an auction that has already started.");
            }
        } else {
            ra.addFlashAttribute("error", "You can only delete your own auctions.");
        }
        return "redirect:/government/auctions";
    }

    @GetMapping("/auction/view/{id}")
    public String viewAuction(@PathVariable Long id,
            Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null)
            return "redirect:/government/auctions";
        User user = getLoggedInUser(session);
        boolean isOwner = user != null && auction.getCreatedBy() != null
                && auction.getCreatedBy().getId().equals(user.getId());
        model.addAttribute("isOwner", isOwner);
        model.addAttribute("auction", auction);
        model.addAttribute("bids", auctionService.getBidsForAuction(id));
        return "government/view_auction";
    }

    // ══════════════════════════════════════════════════
    // TENDER MANAGEMENT
    // ══════════════════════════════════════════════════
    @GetMapping("/tenders")
    public String myTenders(Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        model.addAttribute("tenders", tenderService.getByCreatedBy(user));
        return "government/list_tender";
    }

    @GetMapping("/tender/create")
    public String createTenderForm(Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("tender", new Tender());
        return "government/create_tender";
    }

    @PostMapping("/tender/save")
    public String saveTender(@ModelAttribute Tender tender,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotGovt(session))
            return "redirect:/login";

        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        tender.setCreatedBy(user);

        try {
            tenderService.save(tender);
            ra.addFlashAttribute("success", "Tender published successfully!");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/government/tender/create";
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/government/tenders";
    }

    @GetMapping("/tender/edit/{id}")
    public String editTender(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        Tender tender = tenderService.getById(id);
        if (tender == null)
            return "redirect:/government/tenders";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (tender.getCreatedBy() == null ||
                !tender.getCreatedBy().getId().equals(user.getId())) {
            return "redirect:/government/tenders";
        }
        if (tender.isStarted()) {
            ra.addFlashAttribute("error", "❌ Cannot edit a tender that has already started.");
            return "redirect:/government/tenders";
        }
        model.addAttribute("tender", tender);
        return "government/update_tender";
    }

    @PostMapping("/tender/delete/{id}")
    public String deleteTender(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotGovt(session))
            return "redirect:/login";
        Tender tender = tenderService.getById(id);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (tender != null && tender.getCreatedBy() != null &&
                tender.getCreatedBy().getId().equals(user.getId())) {
            String result = tenderService.deleteIfNotStarted(id);
            if ("SUCCESS".equals(result)) {
                ra.addFlashAttribute("success", "Tender deleted.");
            } else if ("ALREADY_STARTED".equals(result)) {
                ra.addFlashAttribute("error", "❌ Cannot delete a tender that has already started.");
            }
        } else {
            ra.addFlashAttribute("error", "You can only delete your own tenders.");
        }
        return "redirect:/government/tenders";
    }

    @GetMapping("/tender/view/{id}")
    public String viewTender(@PathVariable Long id,
            Model model, HttpSession session) {
        if (isNotGovt(session))
            return "redirect:/login";
        addMeta(model, session);
        Tender tender = tenderService.getById(id);
        if (tender == null)
            return "redirect:/government/tenders";
        model.addAttribute("tender", tender);
        model.addAttribute("bids", tenderService.getBidsForTender(id));
        return "government/view_tender";
    }

    // ══════════════════════════════════════════════════
    // DELETE ACCOUNT
    // ══════════════════════════════════════════════════
    @PostMapping("/delete-account")
    public String deleteAccount(@RequestParam String password,
                                HttpSession session,
                                RedirectAttributes ra) {
        if (isNotGovt(session)) return "redirect:/login";
        String email = (String) session.getAttribute("loggedInUser");
        if (email == null) return "redirect:/login";

        String result = authService.deleteAccount(email, password);
        switch (result) {
            case "SUCCESS":
                session.invalidate();
                ra.addFlashAttribute("success", "✅ Your account has been permanently deleted.");
                return "redirect:/login";
            case "WRONG_PASSWORD":
                ra.addFlashAttribute("error", "❌ Incorrect password. Account was not deleted.");
                return "redirect:/government/dashboard";
            case "ADMIN_BLOCKED":
                ra.addFlashAttribute("error", "❌ Admin accounts cannot be deleted.");
                return "redirect:/government/dashboard";
            default:
                ra.addFlashAttribute("error", "❌ Could not delete account. Please try again.");
                return "redirect:/government/dashboard";
        }
    }
}