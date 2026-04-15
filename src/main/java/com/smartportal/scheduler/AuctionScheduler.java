package com.smartportal.scheduler;

import com.smartportal.model.*;
import com.smartportal.repository.*;
import com.smartportal.service.EmailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
public class AuctionScheduler {

    private static final Logger log = LoggerFactory.getLogger(AuctionScheduler.class);

    private final AuctionRepository auctionRepository;
    private final TenderRepository tenderRepository;
    private final AuctionBidRepository auctionBidRepository;
    private final TenderBidRepository tenderBidRepository;
    private final OtpTokenRepository otpTokenRepository;
    private final EmailService emailService;

    // H-1 FIX: Self-proxy reference for per-entity transaction isolation
    // Spring's @Transactional only works through the proxy, not via `this`
    private final org.springframework.context.ApplicationContext applicationContext;
    private AuctionScheduler self;

    public AuctionScheduler(AuctionRepository auctionRepository,
            TenderRepository tenderRepository,
            AuctionBidRepository auctionBidRepository,
            TenderBidRepository tenderBidRepository,
            OtpTokenRepository otpTokenRepository,
            EmailService emailService,
            org.springframework.context.ApplicationContext applicationContext) {
        this.auctionRepository = auctionRepository;
        this.tenderRepository = tenderRepository;
        this.auctionBidRepository = auctionBidRepository;
        this.tenderBidRepository = tenderBidRepository;
        this.otpTokenRepository = otpTokenRepository;
        this.emailService = emailService;
        this.applicationContext = applicationContext;
    }

    @jakarta.annotation.PostConstruct
    public void init() {
        // Get the Spring proxy so @Transactional is honored on self-invocations
        this.self = applicationContext.getBean(AuctionScheduler.class);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Helper DTO — stores email tasks to fire AFTER transaction commits
    // ══════════════════════════════════════════════════════════════════════════
    private record EmailTask(Runnable action, String description) {}

    // ══════════════════════════════════════════════════════════════════════════
    // AUTO-CLOSE AUCTIONS — every 60 seconds
    // H-1 FIX: Each auction is closed in its own transaction so one failure
    //          does not roll back the entire batch
    // ══════════════════════════════════════════════════════════════════════════
    @Scheduled(fixedRate = 60000)
    public void closeExpiredAuctions() {
        List<Auction> expired = auctionRepository
                .findByStatusAndDeadlineBeforeAndResultDeclaredFalse("OPEN", LocalDateTime.now());

        for (Auction auction : expired) {
            try {
                // Phase 1: DB transaction — all mutations committed atomically
                List<EmailTask> emailTasks = self.closeOneAuction(auction.getId());

                // Phase 2: Emails — sent OUTSIDE the transaction so failures
                //          cannot roll back the committed winner declaration
                for (EmailTask task : emailTasks) {
                    try {
                        task.action().run();
                    } catch (Exception e) {
                        log.warn("Failed to send email ({}): {}", task.description(), e.getMessage());
                    }
                }
            } catch (Exception e) {
                log.error("Failed to close auction {}: {}", auction.getId(), e.getMessage(), e);
            }
        }
    }

    /**
     * Close a single auction within its own transaction.
     * All DB writes (status, winner, bid statuses) are committed atomically.
     * Returns a list of email tasks to execute AFTER the transaction commits.
     */
    @Transactional
    public List<EmailTask> closeOneAuction(Long auctionId) {
        List<EmailTask> emailTasks = new ArrayList<>();

        Auction auction = auctionRepository.findById(auctionId).orElse(null);
        if (auction == null || !"OPEN".equals(auction.getStatus()) || auction.isResultDeclared()) {
            return emailTasks; // already processed or not found
        }

        auction.setStatus("CLOSED");

        // Find highest bidder (AUCTION = highest bid wins)
        Optional<AuctionBid> topBid = auctionBidRepository
                .findTopByAuctionIdOrderByBidAmountDesc(auctionId);

        if (topBid.isPresent()) {
            AuctionBid winBid = topBid.get();
            auction.setWinner(winBid.getBidder());
            auction.setCurrentHighestBid(winBid.getBidAmount());
            auction.setResultDeclared(true);
            auction.setResultDeclaredAt(LocalDateTime.now());
            auctionRepository.save(auction);

            // H-5 FIX: Update all bid statuses FIRST — before any email sends
            winBid.setStatus("WON");
            auctionBidRepository.save(winBid);

            List<AuctionBid> allBids = auctionBidRepository
                    .findByAuctionIdOrderByBidAmountDesc(auctionId);
            for (AuctionBid bid : allBids) {
                if (bid.getBidder() != null
                        && !bid.getBidder().getId().equals(winBid.getBidder().getId())) {
                    bid.setStatus("LOST");
                    auctionBidRepository.save(bid);
                }
            }

            // Collect email tasks — these run AFTER transaction commits
            // Capture values for lambda closures
            final String winnerEmail = winBid.getBidder().getEmail();
            final String winnerName = winBid.getBidder().getName();
            final String auctionTitle = auction.getTitle();
            final Double winAmount = winBid.getBidAmount();

            emailTasks.add(new EmailTask(
                    () -> emailService.sendAuctionWinnerEmail(winnerEmail, winnerName, auctionTitle, winAmount),
                    "auction winner " + auctionId));

            if (auction.getCreatedBy() != null) {
                final String creatorEmail = auction.getCreatedBy().getEmail();
                final String creatorName = auction.getCreatedBy().getName();
                emailTasks.add(new EmailTask(
                        () -> emailService.sendResultToCreator(creatorEmail, creatorName,
                                auctionTitle, winnerName, winAmount, "Auction"),
                        "auction result to creator " + auctionId));
            }

            for (AuctionBid bid : allBids) {
                if (bid.getBidder() != null
                        && !bid.getBidder().getId().equals(winBid.getBidder().getId())) {
                    final String loserEmail = bid.getBidder().getEmail();
                    final String loserName  = bid.getBidder().getName();
                    if (loserEmail != null) {
                        emailTasks.add(new EmailTask(
                                () -> emailService.sendLoserNotification(loserEmail, loserName, auctionTitle, "Auction"),
                                "auction loser " + bid.getBidder().getId()));
                    }
                }
            }
        } else {
            // No bids
            auction.setResultDeclared(true);
            auction.setResultDeclaredAt(LocalDateTime.now());
            auctionRepository.save(auction);
        }

        return emailTasks;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AUTO-CLOSE TENDERS — every 60 seconds (was 5 min — now matches auctions)
    // H-1 FIX: Each tender is closed in its own transaction
    // ══════════════════════════════════════════════════════════════════════════
    @Scheduled(fixedRate = 60000)
    public void closeExpiredTenders() {
        List<Tender> expired = tenderRepository
                .findByStatusAndDeadlineBeforeAndResultDeclaredFalse(
                        "OPEN", LocalDateTime.now());

        for (Tender tender : expired) {
            try {
                // Phase 1: DB transaction
                List<EmailTask> emailTasks = self.closeOneTender(tender.getId());

                // Phase 2: Emails — outside transaction
                for (EmailTask task : emailTasks) {
                    try {
                        task.action().run();
                    } catch (Exception e) {
                        log.warn("Failed to send email ({}): {}", task.description(), e.getMessage());
                    }
                }
            } catch (Exception e) {
                log.error("Failed to close tender {}: {}", tender.getId(), e.getMessage(), e);
            }
        }
    }

    /**
     * Close a single tender within its own transaction.
     * All DB writes (status, winner, bid statuses) are committed atomically.
     * Returns a list of email tasks to execute AFTER the transaction commits.
     */
    @Transactional
    public List<EmailTask> closeOneTender(Long tenderId) {
        List<EmailTask> emailTasks = new ArrayList<>();

        Tender tender = tenderRepository.findById(tenderId).orElse(null);
        if (tender == null || !"OPEN".equals(tender.getStatus()) || tender.isResultDeclared()) {
            return emailTasks; // already processed or not found
        }

        tender.setStatus("CLOSED");

        // Find lowest bidder (TENDER = lowest bid wins)
        Optional<TenderBid> lowestBid = tenderBidRepository
                .findTopByTenderIdOrderByBidAmountAsc(tenderId);

        if (lowestBid.isPresent()) {
            TenderBid winBid = lowestBid.get();
            tender.setWinner(winBid.getCompany());
            tender.setWinningBid(winBid.getBidAmount());
            tender.setResultDeclared(true);
            tender.setResultDeclaredAt(LocalDateTime.now());
            tenderRepository.save(tender);

            // Update all bid statuses FIRST — before any email sends
            winBid.setStatus("ACCEPTED");
            tenderBidRepository.save(winBid);

            List<TenderBid> allBids = tenderBidRepository
                    .findByTenderIdOrderByBidAmountAsc(tenderId);
            for (TenderBid bid : allBids) {
                if (bid.getCompany() != null
                        && !bid.getCompany().getId().equals(winBid.getCompany().getId())) {
                    bid.setStatus("REJECTED");
                    tenderBidRepository.save(bid);
                }
            }

            // Collect email tasks — these run AFTER transaction commits
            final String winnerEmail = winBid.getCompany().getEmail();
            final String winnerName = winBid.getCompany().getName();
            final String tenderTitle = tender.getTitle();
            final Double winAmount = winBid.getBidAmount();

            emailTasks.add(new EmailTask(
                    () -> emailService.sendTenderWinnerEmail(winnerEmail, winnerName, tenderTitle, winAmount),
                    "tender winner " + tenderId));

            if (tender.getCreatedBy() != null) {
                final String creatorEmail = tender.getCreatedBy().getEmail();
                final String creatorName = tender.getCreatedBy().getName();
                emailTasks.add(new EmailTask(
                        () -> emailService.sendResultToCreator(creatorEmail, creatorName,
                                tenderTitle, winnerName, winAmount, "Tender"),
                        "tender result to creator " + tenderId));
            }

            for (TenderBid bid : allBids) {
                if (bid.getCompany() != null
                        && !bid.getCompany().getId().equals(winBid.getCompany().getId())) {
                    final String loserEmail = bid.getCompany().getEmail();
                    final String loserName  = bid.getCompany().getName();
                    if (loserEmail != null) {
                        emailTasks.add(new EmailTask(
                                () -> emailService.sendLoserNotification(loserEmail, loserName, tenderTitle, "Tender"),
                                "tender loser " + bid.getCompany().getId()));
                    }
                }
            }
        } else {
            tender.setResultDeclared(true);
            tender.setResultDeclaredAt(LocalDateTime.now());
            tenderRepository.save(tender);
        }

        return emailTasks;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // M-5 FIX: Clean up expired OTP tokens — runs every hour
    // ══════════════════════════════════════════════════════════════════════════
    @Scheduled(fixedRate = 3600000)
    public void cleanupExpiredOtps() {
        try {
            self.doCleanupExpiredOtps();
        } catch (Exception e) {
            log.warn("Failed to clean up expired OTPs: {}", e.getMessage());
        }
    }

    @Transactional
    public void doCleanupExpiredOtps() {
        otpTokenRepository.deleteExpiredTokens(LocalDateTime.now());
        log.info("Cleaned up expired OTP tokens");
    }
}