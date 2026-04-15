package com.smartportal.controller;

import com.smartportal.model.*;
import com.smartportal.repository.UserRepository;
import com.smartportal.service.AuctionService;
import com.smartportal.service.TenderService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final AuctionService auctionService;
    private final TenderService tenderService;
    private final UserRepository userRepository;
    private final com.smartportal.util.FileUploadHelper fileUploadHelper;

    // BUG-01 FIX: Inject admin username from config instead of hardcoding "admin"
    @Value("${app.admin.username}")
    private String adminUsername;

    public AdminController(AuctionService auctionService,
            TenderService tenderService,
            UserRepository userRepository,
            com.smartportal.util.FileUploadHelper fileUploadHelper) {
        this.auctionService = auctionService;
        this.tenderService = tenderService;
        this.userRepository = userRepository;
        this.fileUploadHelper = fileUploadHelper;
    }

    private boolean isNotAdmin(HttpSession session) {
        String role = (String) session.getAttribute("userRole");
        return !"ADMIN".equals(role);
    }

    private void addAdminMeta(Model model, HttpSession session) {
        String email = (String) session.getAttribute("loggedInUser");
        String displayName = "Admin";
        // BUG-01 FIX: Use injected adminUsername, not hardcoded "admin"
        if (email != null && !email.equalsIgnoreCase(adminUsername)) {
            displayName = userRepository.findByEmail(email)
                    .map(u -> u.getName())
                    .orElse(email);
        }
        model.addAttribute("adminName", displayName);
    }

    // ══════════════════════════════════════════════════
    // DASHBOARD
    // ══════════════════════════════════════════════════
    @GetMapping({ "/", "/dashboard" })
    public String dashboard(Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);

        List<User> allUsers = userRepository.findAll();
        model.addAttribute("totalUsers", allUsers.size());
        model.addAttribute("govtUsers", userRepository.findByRole("GOVERNMENT").size());
        model.addAttribute("companyUsers", userRepository.findByRole("COMPANY").size());
        model.addAttribute("regularUsers", userRepository.findByRole("USER").size());

        model.addAttribute("totalAuctions", auctionService.getAll().size());
        model.addAttribute("openAuctions", auctionService.getOpen().size());
        model.addAttribute("closedAuctions", auctionService.getClosed().size());

        model.addAttribute("totalTenders", tenderService.getAll().size());
        model.addAttribute("openTenders", tenderService.getOpen().size());
        model.addAttribute("closedTenders", tenderService.getClosed().size());

        model.addAttribute("recentAuctions", auctionService.getAll()
                .stream().limit(5).toList());
        model.addAttribute("recentTenders", tenderService.getAll()
                .stream().limit(5).toList());
        model.addAttribute("recentUsers", allUsers
                .stream().limit(5).toList());

        return "admin/dashboard";
    }

    // ══════════════════════════════════════════════════
    // USER MANAGEMENT
    // ══════════════════════════════════════════════════
    @GetMapping("/users")
    public String listUsers(Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        model.addAttribute("users", userRepository.findAll());
        return "admin/users";
    }

    @PostMapping("/user/toggle/{id}")
    public String toggleUser(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";

        String adminEmail = (String) session.getAttribute("loggedInUser");
        userRepository.findById(id).ifPresent(u -> {
            if (u.getEmail().equalsIgnoreCase(adminEmail)) {
                ra.addFlashAttribute("error", "❌ You cannot block your own account.");
                return;
            }
            u.setActive(!u.isActive());
            userRepository.save(u);
            ra.addFlashAttribute("success", "User status updated.");
        });
        if (!ra.getFlashAttributes().containsKey("success")
                && !ra.getFlashAttributes().containsKey("error")) {
            ra.addFlashAttribute("error", "User not found.");
        }
        return "redirect:/admin/users";
    }

    // ══════════════════════════════════════════════════
    // AUCTION MANAGEMENT
    // ══════════════════════════════════════════════════
    @GetMapping("/auctions")
    public String listAuctions(Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        model.addAttribute("auctions", auctionService.getAll());
        return "admin/list_auction";
    }

    @GetMapping("/auction/create")
    public String createAuctionForm(Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        model.addAttribute("auction", new Auction());
        return "admin/create_auction";
    }

    @PostMapping("/auction/save")
    public String saveAuction(@ModelAttribute Auction auction,
            @RequestParam(value = "imageFile", required = false) MultipartFile file,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";

        String email = (String) session.getAttribute("loggedInUser");
        // BUG-01 FIX: Use injected adminUsername, not hardcoded "admin"
        if (email != null && !email.equalsIgnoreCase(adminUsername)) {
            userRepository.findByEmail(email)
                    .ifPresent(auction::setCreatedBy);
        }

        if (file != null && !file.isEmpty()) {
            try {
                String fileName = fileUploadHelper.saveImage(file);
                auction.setPhoto(fileName);
            } catch (IllegalArgumentException e) {
                ra.addFlashAttribute("error", "❌ " + e.getMessage());
                return "redirect:/admin/auction/create";
            } catch (java.io.IOException e) {
                ra.addFlashAttribute("error", "❌ File upload failed: " + e.getMessage());
                return "redirect:/admin/auction/create";
            }
        } else if (auction.getId() != null) {
            Auction existing = auctionService.getById(auction.getId());
            if (existing != null)
                auction.setPhoto(existing.getPhoto());
        }

        if (auction.getDurationMinutes() != null
                && auction.getDurationMinutes() < 30) {
            ra.addFlashAttribute("error", "Auction duration must be at least 30 minutes.");
            return "redirect:/admin/auction/create";
        }

        try {
            auctionService.save(auction, true);
            ra.addFlashAttribute("success", "Auction saved successfully!");
        } catch (IllegalStateException | IllegalArgumentException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/admin/auctions";
    }

    @GetMapping("/auction/edit/{id}")
    public String editAuction(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null)
            return "redirect:/admin/auctions";
        model.addAttribute("auction", auction);
        return "admin/update_auction";
    }

    @PostMapping("/auction/delete/{id}")
    public String deleteAuction(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";
        String result = auctionService.adminDelete(id);
        if ("SUCCESS".equals(result)) {
            ra.addFlashAttribute("success", "Auction deleted.");
        } else {
            ra.addFlashAttribute("error", "❌ Auction not found.");
        }
        return "redirect:/admin/auctions";
    }

    @GetMapping("/auction/view/{id}")
    public String viewAuction(@PathVariable Long id,
            Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null)
            return "redirect:/admin/auctions";
        model.addAttribute("auction", auction);
        model.addAttribute("bids", auctionService.getBidsForAuction(id));
        return "admin/view_auction";
    }

    // ══════════════════════════════════════════════════
    // TENDER MANAGEMENT
    // ══════════════════════════════════════════════════
    @GetMapping("/tenders")
    public String listTenders(Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        model.addAttribute("tenders", tenderService.getAll());
        return "admin/list_tender";
    }

    @GetMapping("/tender/create")
    public String createTenderForm(Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        model.addAttribute("tender", new Tender());
        return "admin/create_tender";
    }

    @PostMapping("/tender/save")
    public String saveTender(@ModelAttribute Tender tender,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";
        String email = (String) session.getAttribute("loggedInUser");
        // BUG-01 FIX: Use injected adminUsername, not hardcoded "admin"
        if (email != null && !email.equalsIgnoreCase(adminUsername)) {
            userRepository.findByEmail(email)
                    .ifPresent(tender::setCreatedBy);
        }

        try {
            tenderService.save(tender, true);
            ra.addFlashAttribute("success", "Tender saved successfully!");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/tender/create";
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/admin/tenders";
    }

    @GetMapping("/tender/edit/{id}")
    public String editTender(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        Tender tender = tenderService.getById(id);
        if (tender == null)
            return "redirect:/admin/tenders";
        model.addAttribute("tender", tender);
        return "admin/update_tender";
    }

    @PostMapping("/tender/delete/{id}")
    public String deleteTender(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotAdmin(session))
            return "redirect:/login";
        String result = tenderService.adminDelete(id);
        if ("SUCCESS".equals(result)) {
            ra.addFlashAttribute("success", "Tender deleted.");
        } else {
            ra.addFlashAttribute("error", "❌ Tender not found.");
        }
        return "redirect:/admin/tenders";
    }

    @GetMapping("/tender/view/{id}")
    public String viewTender(@PathVariable Long id,
            Model model, HttpSession session) {
        if (isNotAdmin(session))
            return "redirect:/login";
        addAdminMeta(model, session);
        Tender tender = tenderService.getById(id);
        if (tender == null)
            return "redirect:/admin/tenders";
        model.addAttribute("tender", tender);
        model.addAttribute("bids", tenderService.getBidsForTender(id));
        return "admin/view_tender";
    }
}