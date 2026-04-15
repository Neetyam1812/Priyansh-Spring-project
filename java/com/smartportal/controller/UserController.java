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
import java.util.List;

@Controller
@RequestMapping("/user")
public class UserController {

    private final AuctionService auctionService;
    private final UserRepository userRepository;
    private final com.smartportal.util.FileUploadHelper fileUploadHelper;
    private final TenderService tenderService;
    private final AuthService authService;

    public UserController(AuctionService auctionService,
                          UserRepository userRepository,
                          com.smartportal.util.FileUploadHelper fileUploadHelper,
                          TenderService tenderService,
                          AuthService authService) {
        this.auctionService = auctionService;
        this.userRepository = userRepository;
        this.fileUploadHelper = fileUploadHelper;
        this.tenderService = tenderService;
        this.authService = authService;
    }

    // ── Helpers ────────────────────────────────────────
    private User getLoggedInUser(HttpSession session) {
        String email = (String) session.getAttribute("loggedInUser");
        if (email == null) return null;
        return userRepository.findByEmail(email).orElse(null);
    }

    private void addMeta(Model model, HttpSession session) {
        User user = getLoggedInUser(session);
        if (user != null) {
            model.addAttribute("userName", user.getName());
            model.addAttribute("userObj",  user);
        }
    }

    private boolean isNotUser(HttpSession session) {
        String role = (String) session.getAttribute("userRole");
        return !"USER".equals(role);
    }

    // ══════════════════════════════════════════════════
    //  DASHBOARD
    // ══════════════════════════════════════════════════
    @GetMapping({"/", "/dashboard"})
    public String dashboard(Model model, HttpSession session) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";

        List<AuctionBid> myBids = auctionService.getBidsByUser(user);
        List<Auction> myAuctions = auctionService.getByCreatedBy(user);
        long wonCount = myBids.stream()
            .filter(b -> b.getAuction() != null
                && b.getAuction().getWinner() != null
                && b.getAuction().getWinner().getId() != null
                && b.getAuction().getWinner().getId().equals(user.getId()))
            .count();
        long lostCount = myBids.stream()
            .filter(b -> b.getAuction() != null
                && "CLOSED".equals(b.getAuction().getStatus())
                && (b.getAuction().getWinner() == null
                    || !b.getAuction().getWinner().getId().equals(user.getId())))
            .count();

        model.addAttribute("myBids",      myBids);
        model.addAttribute("myAuctions",  myAuctions);
        model.addAttribute("wonCount",    wonCount);
        model.addAttribute("lostCount",   lostCount);
        model.addAttribute("openAuctions", auctionService.getOpen().size());
        model.addAttribute("recentAuctions",
            auctionService.getOpen().stream().limit(5).toList());

        return "user/dashboard";
    }

    // ══════════════════════════════════════════════════
    //  BROWSE AUCTIONS
    // ══════════════════════════════════════════════════
    @GetMapping("/auctions")
    public String browseAuctions(Model model, HttpSession session) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("auctions", auctionService.getAll());
        return "user/list_auction";
    }

    @GetMapping("/auction/view/{id}")
    public String viewAuction(@PathVariable Long id,
                              Model model, HttpSession session) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);

        Auction auction = auctionService.getById(id);
        if (auction == null) return "redirect:/user/auctions";

        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        List<AuctionBid> bids = auctionService.getBidsForAuction(id);

        boolean alreadyBid = bids.stream()
            .anyMatch(b -> b.getBidder() != null
                && b.getBidder().getId() != null
                && b.getBidder().getId().equals(user.getId()));
        boolean isOwner = auction.getCreatedBy() != null
            && auction.getCreatedBy().getId().equals(user.getId());

        model.addAttribute("auction",    auction);
        model.addAttribute("bids",       bids);
        model.addAttribute("alreadyBid", alreadyBid);
        model.addAttribute("isOwner",    isOwner);

        return "user/view_auction";
    }

    @PostMapping("/auction/bid/{id}")
    public String placeBid(@PathVariable Long id,
                           @RequestParam Double bidAmount,
                           HttpSession session,
                           RedirectAttributes ra) {
        if (isNotUser(session)) return "redirect:/login";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";

        String result = auctionService.placeBid(id, user, bidAmount);
        switch (result) {
            case "SUCCESS":
                ra.addFlashAttribute("success", "✅ Bid placed successfully!");
                break;
            case "BID_TOO_LOW":
                ra.addFlashAttribute("error",
                    "❌ Bid must be higher than the current highest bid.");
                break;
            case "OWN_AUCTION":
                ra.addFlashAttribute("error",
                    "❌ You cannot bid on your own auction.");
                break;
            case "ALREADY_CLOSED":
                ra.addFlashAttribute("error", "❌ This auction has closed.");
                break;
            case "ALREADY_BID":
                ra.addFlashAttribute("error",
                    "❌ You have already placed a bid on this auction.");
                break;
            case "CONCURRENT_BID":
                ra.addFlashAttribute("error",
                    "⚠️ Another bid was placed at the same time. Please refresh and try again.");
                break;
            default:
                ra.addFlashAttribute("error", "❌ Could not place bid.");
        }
        return "redirect:/user/auction/view/" + id;
    }

    // ══════════════════════════════════════════════════
    //  MY BIDS
    // ══════════════════════════════════════════════════
    @GetMapping("/my-bids")
    public String myBids(Model model, HttpSession session) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        model.addAttribute("bids", auctionService.getBidsByUser(user));
        return "user/my_bids";
    }

    // ══════════════════════════════════════════════════
    //  MY AUCTIONS — Create / Edit / Delete
    // ══════════════════════════════════════════════════
    @GetMapping("/my-auctions")
    public String myAuctions(Model model, HttpSession session) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        model.addAttribute("auctions", auctionService.getByCreatedBy(user));
        return "user/my_auctions";
    }

    @GetMapping("/auction/create")
    public String createAuctionForm(Model model, HttpSession session) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("auction", new Auction());
        return "user/create_auction";
    }

    @PostMapping("/auction/save")
    public String saveAuction(@ModelAttribute Auction auction,
            @RequestParam(value = "imageFile", required = false) MultipartFile file,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotUser(session)) return "redirect:/login";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        auction.setCreatedBy(user);

        if (file != null && !file.isEmpty()) {
            try {
                String fileName = fileUploadHelper.saveImage(file);
                auction.setPhoto(fileName);
            } catch (IllegalArgumentException e) {
                ra.addFlashAttribute("error", "❌ " + e.getMessage());
                return "redirect:/user/auction/create";
            } catch (java.io.IOException e) {
                ra.addFlashAttribute("error", "❌ File upload failed: " + e.getMessage());
                return "redirect:/user/auction/create";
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
            return "redirect:/user/auction/create";
        }

        try {
            auctionService.save(auction);
            ra.addFlashAttribute("success", "Auction published!");
        } catch (IllegalStateException | IllegalArgumentException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/user/my-auctions";
    }

    @GetMapping("/auction/edit/{id}")
    public String editAuction(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotUser(session)) return "redirect:/login";
        addMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null) return "redirect:/user/my-auctions";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (auction.getCreatedBy() == null ||
                !auction.getCreatedBy().getId().equals(user.getId())) {
            return "redirect:/user/my-auctions";
        }
        if (auction.isStarted()) {
            ra.addFlashAttribute("error", "❌ Cannot edit an auction that has already started.");
            return "redirect:/user/my-auctions";
        }
        model.addAttribute("auction", auction);
        return "user/update_auction";
    }

    @PostMapping("/auction/delete/{id}")
    public String deleteAuction(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotUser(session)) return "redirect:/login";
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
        return "redirect:/user/my-auctions";
    }

    // ══════════════════════════════════════════════════
    //  TENDERS — BLOCKED for USER role (no create, browse, or participate)
    // ══════════════════════════════════════════════════
    // Per RBAC: User role has NO access to Tenders.
    // Removed: /user/tenders and /user/tender/view/{id} endpoints.

    // ══════════════════════════════════════════════════
    //  DELETE ACCOUNT
    // ══════════════════════════════════════════════════
    @PostMapping("/delete-account")
    public String deleteAccount(@RequestParam String password,
                                HttpSession session,
                                RedirectAttributes ra) {
        if (isNotUser(session)) return "redirect:/login";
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
                return "redirect:/user/dashboard";
            case "ADMIN_BLOCKED":
                ra.addFlashAttribute("error", "❌ Admin accounts cannot be deleted.");
                return "redirect:/user/dashboard";
            default:
                ra.addFlashAttribute("error", "❌ Could not delete account. Please try again.");
                return "redirect:/user/dashboard";
        }
    }
}