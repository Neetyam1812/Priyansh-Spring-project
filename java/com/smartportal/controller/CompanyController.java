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
@RequestMapping("/company")
public class CompanyController {

    private final AuctionService auctionService;
    private final TenderService tenderService;
    private final UserRepository userRepository;
    private final com.smartportal.util.FileUploadHelper fileUploadHelper;
    private final AuthService authService;

    public CompanyController(AuctionService auctionService,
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

    // ── Helpers ────────────────────────────────────────
    private User getLoggedInUser(HttpSession session) {
        String email = (String) session.getAttribute("loggedInUser");
        if (email == null)
            return null;
        return userRepository.findByEmail(email).orElse(null);
    }

    private void addMeta(Model model, HttpSession session) {
        User user = getLoggedInUser(session);
        if (user != null) {
            model.addAttribute("companyName", user.getName());
            model.addAttribute("companyOrg", user.getOrganisation());
            model.addAttribute("companyUser", user);
        }
    }

    private boolean isNotCompany(HttpSession session) {
        String role = (String) session.getAttribute("userRole");
        return !"COMPANY".equals(role);
    }

    @GetMapping({ "/", "/dashboard" })
    public String dashboard(Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";

        // Auctions created by this company
        List<Auction> myAuctions = auctionService.getByCreatedBy(user);
        // Bids placed by this company on auctions
        List<AuctionBid> myAuctionBids = auctionService.getBidsByUser(user);
        // Tender proposals submitted by this company
        List<TenderBid> myTenderBids = tenderService.getBidsByCompany(user);

        model.addAttribute("myAuctions", myAuctions);
        model.addAttribute("myAuctionBids", myAuctionBids);
        model.addAttribute("myTenderBids", myTenderBids);
        model.addAttribute("openAuctions", auctionService.getOpen().size());
        model.addAttribute("openTenders", tenderService.getOpen().size());
        model.addAttribute("wonAuctions",
                myAuctionBids.stream()
                        .filter(b -> b.getAuction() != null
                                && b.getAuction().getWinner() != null
                                && b.getAuction().getWinner().getId() != null
                                && b.getAuction().getWinner().getId().equals(user.getId()))
                        .count());
        model.addAttribute("wonTenders",
                myTenderBids.stream()
                        .filter(b -> b.getTender() != null
                                && b.getTender().getWinner() != null
                                && b.getTender().getWinner().getId() != null
                                && b.getTender().getWinner().getId().equals(user.getId()))
                        .count());

        return "company/dashboard";
    }

    // ══════════════════════════════════════════════════
    // BROWSE & BID ON AUCTIONS
    // ══════════════════════════════════════════════════
    @GetMapping("/auctions")
    public String browseAuctions(Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("auctions", auctionService.getAll());
        return "company/list_auction";
    }

    @GetMapping("/auction/view/{id}")
    public String viewAuction(@PathVariable Long id,
            Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null)
            return "redirect:/company/auctions";
        model.addAttribute("auction", auction);
        model.addAttribute("bids", auctionService.getBidsForAuction(id));

        // Check if this company already bid
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        boolean alreadyBid = auctionService.getBidsForAuction(id).stream()
                .anyMatch(b -> b.getBidder() != null
                        && b.getBidder().getId() != null
                        && b.getBidder().getId().equals(user.getId()));
        model.addAttribute("alreadyBid", alreadyBid);
        model.addAttribute("isOwner",
                auction.getCreatedBy() != null
                        && auction.getCreatedBy().getId().equals(user.getId()));

        return "company/view_auction";
    }

    @PostMapping("/auction/bid/{id}")
    public String placeBid(@PathVariable Long id,
            @RequestParam Double bidAmount,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotCompany(session))
            return "redirect:/login";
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
                ra.addFlashAttribute("error",
                        "❌ This auction is closed.");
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
        return "redirect:/company/auction/view/" + id;
    }

    // ── Company's own auctions (create/manage) ─────────
    @GetMapping("/my-auctions")
    public String myAuctions(Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        model.addAttribute("auctions", auctionService.getByCreatedBy(user));
        return "company/my_auctions";
    }

    @GetMapping("/auction/create")
    public String createAuctionForm(Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("auction", new Auction());
        return "company/create_auction";
    }

    @PostMapping("/auction/save")
    public String saveAuction(@ModelAttribute Auction auction,
            @RequestParam(value = "imageFile", required = false) MultipartFile file,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotCompany(session))
            return "redirect:/login";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        auction.setCreatedBy(user);

        if (file != null && !file.isEmpty()) {
            try {
                String fileName = fileUploadHelper.saveImage(file);
                auction.setPhoto(fileName);
            } catch (IllegalArgumentException e) {
                ra.addFlashAttribute("error", "❌ " + e.getMessage());
                return "redirect:/company/auction/create";
            } catch (java.io.IOException e) {
                ra.addFlashAttribute("error", "❌ File upload failed: " + e.getMessage());
                return "redirect:/company/auction/create";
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
            return "redirect:/company/auction/create";
        }

        try {
            auctionService.save(auction);
            ra.addFlashAttribute("success", "Auction published!");
        } catch (IllegalStateException | IllegalArgumentException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/company/my-auctions";
    }

    @GetMapping("/auction/edit/{id}")
    public String editAuction(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        Auction auction = auctionService.getById(id);
        if (auction == null)
            return "redirect:/company/my-auctions";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (auction.getCreatedBy() == null ||
                !auction.getCreatedBy().getId().equals(user.getId())) {
            return "redirect:/company/my-auctions";
        }
        if (auction.isStarted()) {
            ra.addFlashAttribute("error", "❌ Cannot edit an auction that has already started.");
            return "redirect:/company/my-auctions";
        }
        model.addAttribute("auction", auction);
        return "company/update_auction";
    }

    @PostMapping("/auction/delete/{id}")
    public String deleteAuction(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotCompany(session))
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
        return "redirect:/company/my-auctions";
    }

    // ── My Auction Bids ────────────────────────────────
    @GetMapping("/my-bids")
    public String myBids(Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        model.addAttribute("auctionBids", auctionService.getBidsByUser(user));
        model.addAttribute("tenderBids", tenderService.getBidsByCompany(user));
        return "company/my_bids";
    }

    // ══════════════════════════════════════════════════
    // TENDERS — Browse & Submit Proposals
    // ══════════════════════════════════════════════════
    @GetMapping("/tenders")
    public String browseTenders(Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("tenders", tenderService.getOpen());
        return "company/list_tender";
    }

    @GetMapping("/tender/view/{id}")
    public String viewTender(@PathVariable Long id,
            Model model, HttpSession session) {
        if (isNotCompany(session))
            return "redirect:/login";
        addMeta(model, session);
        Tender tender = tenderService.getById(id);
        if (tender == null)
            return "redirect:/company/tenders";
        model.addAttribute("tender", tender);

        // BUG-14 FIX: Only show competing bids after tender is closed or result declared
        if ("CLOSED".equals(tender.getStatus()) || tender.isResultDeclared()) {
            model.addAttribute("bids", tenderService.getBidsForTender(id));
        } else {
            model.addAttribute("bidCount", tenderService.getBidsForTender(id).size());
        }

        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        boolean alreadySubmitted = tenderService.getBidsForTender(id).stream()
                .anyMatch(b -> b.getCompany() != null
                        && b.getCompany().getId() != null
                        && b.getCompany().getId().equals(user.getId()));
        model.addAttribute("alreadySubmitted", alreadySubmitted);

        return "company/view_tender";
    }

    @PostMapping("/tender/submit/{id}")
    public String submitTenderProposal(
            @PathVariable Long id,
            @RequestParam Double bidAmount,
            @RequestParam(required = false) String proposal,
            @RequestParam(value = "docFile", required = false) MultipartFile docFile,
            HttpSession session,
            RedirectAttributes ra) {

        if (isNotCompany(session))
            return "redirect:/login";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";

        String docPath = null;
        if (docFile != null && !docFile.isEmpty()) {
            try {
                docPath = fileUploadHelper.saveDocument(docFile);
            } catch (IllegalArgumentException e) {
                ra.addFlashAttribute("error", "❌ " + e.getMessage());
                return "redirect:/company/tender/view/" + id;
            } catch (java.io.IOException e) {
                ra.addFlashAttribute("error", "❌ Document upload failed: " + e.getMessage());
                return "redirect:/company/tender/view/" + id;
            }
        }

        String result = tenderService.fillTender(id, user, bidAmount, proposal, docPath);
        switch (result) {
            case "SUCCESS":
                ra.addFlashAttribute("success",
                        "✅ Proposal submitted successfully!");
                break;
            case "ALREADY_SUBMITTED":
                ra.addFlashAttribute("error",
                        "❌ You already submitted a proposal for this tender.");
                break;
            case "ALREADY_CLOSED":
                ra.addFlashAttribute("error",
                        "❌ This tender is no longer accepting proposals.");
                break;
            // BUG-12 FIX: Handle self-submission case
            case "OWN_TENDER":
                ra.addFlashAttribute("error",
                        "❌ You cannot submit a proposal for your own tender.");
                break;
            // BUG-08 FIX: Handle invalid amount case
            case "INVALID_AMOUNT":
                ra.addFlashAttribute("error",
                        "❌ Please enter a valid positive bid amount.");
                break;
            default:
                ra.addFlashAttribute("error", "❌ Could not submit proposal.");
        }
        return "redirect:/company/tender/view/" + id;
    }

    // ══════════════════════════════════════════════════
    // TENDERS — Company Create & Manage Own Tenders
    // ══════════════════════════════════════════════════
    @GetMapping("/tender/create")
    public String createTenderForm(Model model, HttpSession session) {
        if (isNotCompany(session)) return "redirect:/login";
        addMeta(model, session);
        model.addAttribute("tender", new Tender());
        return "company/create_tender";
    }

    @PostMapping("/tender/save")
    public String saveTender(@ModelAttribute Tender tender,
            HttpSession session, RedirectAttributes ra) {
        if (isNotCompany(session)) return "redirect:/login";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        tender.setCreatedBy(user);
        try {
            tenderService.save(tender);
            ra.addFlashAttribute("success", "Tender published successfully!");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/company/tender/create";
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/company/my-tenders";
    }

    @GetMapping("/my-tenders")
    public String myTenders(Model model, HttpSession session) {
        if (isNotCompany(session)) return "redirect:/login";
        addMeta(model, session);
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        model.addAttribute("tenders", tenderService.getByCreatedBy(user));
        return "company/my_tenders";
    }

    @GetMapping("/tender/edit/{id}")
    public String editTender(@PathVariable Long id,
            Model model, HttpSession session,
            RedirectAttributes ra) {
        if (isNotCompany(session)) return "redirect:/login";
        addMeta(model, session);
        Tender tender = tenderService.getById(id);
        if (tender == null) return "redirect:/company/my-tenders";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        if (tender.getCreatedBy() == null ||
                !tender.getCreatedBy().getId().equals(user.getId())) {
            return "redirect:/company/my-tenders";
        }
        if (tender.isStarted()) {
            ra.addFlashAttribute("error", "❌ Cannot edit a tender that has already started.");
            return "redirect:/company/my-tenders";
        }
        model.addAttribute("tender", tender);
        return "company/update_tender";
    }

    @PostMapping("/tender/update")
    public String updateTender(@ModelAttribute Tender tender,
            HttpSession session, RedirectAttributes ra) {
        if (isNotCompany(session)) return "redirect:/login";
        User user = getLoggedInUser(session);
        if (user == null) return "redirect:/login";
        tender.setCreatedBy(user);
        try {
            tenderService.save(tender);
            ra.addFlashAttribute("success", "Tender updated successfully!");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            return "redirect:/company/tender/edit/" + tender.getId();
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("error", "❌ " + e.getMessage());
        }
        return "redirect:/company/my-tenders";
    }

    @PostMapping("/tender/delete/{id}")
    public String deleteTender(@PathVariable Long id,
            HttpSession session,
            RedirectAttributes ra) {
        if (isNotCompany(session)) return "redirect:/login";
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
        return "redirect:/company/my-tenders";
    }

    // ══════════════════════════════════════════════════
    // DELETE ACCOUNT
    // ══════════════════════════════════════════════════
    @PostMapping("/delete-account")
    public String deleteAccount(@RequestParam String password,
                                HttpSession session,
                                RedirectAttributes ra) {
        if (isNotCompany(session)) return "redirect:/login";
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
                return "redirect:/company/dashboard";
            case "ADMIN_BLOCKED":
                ra.addFlashAttribute("error", "❌ Admin accounts cannot be deleted.");
                return "redirect:/company/dashboard";
            default:
                ra.addFlashAttribute("error", "❌ Could not delete account. Please try again.");
                return "redirect:/company/dashboard";
        }
    }
}