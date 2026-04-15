package com.smartportal.controller;

import com.smartportal.model.Auction;
import com.smartportal.model.Tender;
import com.smartportal.service.AuctionService;
import com.smartportal.service.TenderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.util.List;

@Controller
public class HomeController {

    private static final Logger log = LoggerFactory.getLogger(HomeController.class);

    private final AuctionService auctionService;
    private final TenderService tenderService;

    public HomeController(AuctionService auctionService,
            TenderService tenderService) {
        this.auctionService = auctionService;
        this.tenderService = tenderService;
    }

    // ── Home ───────────────────────────────────────────
    @GetMapping("/")
    public String home(Model model) {

        // FIX: Cache results — avoids double DB call for same data
        List<Auction> openAuctions = auctionService.getOpen();
        List<Tender> openTenders = tenderService.getOpen();

        model.addAttribute("totalAuctions", auctionService.getAll().size());
        model.addAttribute("openAuctions", openAuctions.size());
        model.addAttribute("totalTenders", tenderService.getAll().size());
        model.addAttribute("openTenders", openTenders.size());
        model.addAttribute("recentAuctions", openAuctions);
        model.addAttribute("recentTenders", openTenders);

        return "index";
    }

    // ── Public Auction List ────────────────────────────
    @GetMapping("/auctions")
    public String auctions(Model model) {
        model.addAttribute("auctions", auctionService.getOpen());
        return "auction";
    }

    // ── Public Tender List ─────────────────────────────
    @GetMapping("/tenders")
    public String tenders(Model model) {
        model.addAttribute("tenders", tenderService.getOpen());
        return "tender";
    }

    // ── About ──────────────────────────────────────────
    @GetMapping("/about")
    public String about() {
        return "about";
    }

    // ── Contact GET ────────────────────────────────────
    @GetMapping("/contact")
    public String contact() {
        return "contact";
    }

    // ── Contact POST ───────────────────────────────────
    @PostMapping("/contact")
    public String submitContact(@RequestParam String name,
            @RequestParam String email,
            @RequestParam String subject,
            @RequestParam String message,
            RedirectAttributes ra) {

        log.info("Contact form — name={} | email={} | subject={}", name, email, subject);

        ra.addFlashAttribute("success",
                "Thank you " + name + "! We'll respond to " + email + " within 24 hours.");
        return "redirect:/contact";
    }
}