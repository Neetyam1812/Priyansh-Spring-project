package com.smartportal.service;

import com.smartportal.model.*;
import com.smartportal.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Service
public class AuctionService {

    private static final Logger log = LoggerFactory.getLogger(AuctionService.class);

    private final AuctionRepository auctionRepository;
    private final AuctionBidRepository bidRepository;
    private final EmailService emailService;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a");

    public AuctionService(AuctionRepository auctionRepository,
            AuctionBidRepository bidRepository,
            EmailService emailService) {
        this.auctionRepository = auctionRepository;
        this.bidRepository = bidRepository;
        this.emailService = emailService;
    }

    @Transactional
    public Auction save(Auction auction) {
        return save(auction, false);
    }

    /**
     * Save auction with optional admin bypass.
     * BUG-05 FIX: When updating (id != null), fetch the existing entity and merge
     * only the form-editable fields. This prevents winner, resultDeclared,
     * resultDeclaredAt, createdAt, and bids from being wiped by a null-filled
     * @ModelAttribute object.
     */
    @Transactional
    public Auction save(Auction auction, boolean isAdmin) {

        boolean isNew = (auction.getId() == null);

        if (!isNew) {
            // BUG-05 FIX: Fetch existing record and merge only editable fields
            Auction existing = auctionRepository.findById(auction.getId())
                    .orElseThrow(() -> new IllegalArgumentException("Auction not found: " + auction.getId()));

            if (!isAdmin && existing.isStarted()) {
                throw new IllegalStateException("Cannot edit an auction that has already started.");
            }

            // Copy only form-editable fields
            existing.setTitle(auction.getTitle());
            existing.setDescription(auction.getDescription());
            existing.setStartingPrice(auction.getStartingPrice());
            existing.setAuctionDate(auction.getAuctionDate());
            existing.setAuctionTime(auction.getAuctionTime());
            existing.setDurationMinutes(auction.getDurationMinutes());
            // Photo: only update if a new photo was provided
            if (auction.getPhoto() != null && !auction.getPhoto().isBlank()) {
                existing.setPhoto(auction.getPhoto());
            }

            if (existing.getAuctionDate() == null
                    || existing.getAuctionTime() == null
                    || existing.getDurationMinutes() == null) {
                throw new IllegalArgumentException("Auction date, time, and duration are all required.");
            }
            LocalDateTime start = LocalDateTime.of(existing.getAuctionDate(), existing.getAuctionTime());
            existing.setDeadline(start.plusMinutes(existing.getDurationMinutes()));

            return auctionRepository.save(existing);
        }

        // ── New auction ───────────────────────────────────────────────────────
        if (auction.getAuctionDate() == null
                || auction.getAuctionTime() == null
                || auction.getDurationMinutes() == null) {
            throw new IllegalArgumentException("Auction date, time, and duration are all required.");
        }

        LocalDateTime start = LocalDateTime.of(auction.getAuctionDate(), auction.getAuctionTime());
        auction.setDeadline(start.plusMinutes(auction.getDurationMinutes()));

        Auction saved = auctionRepository.save(auction);

        try {
            if (saved.getCreatedBy() != null && saved.getCreatedBy().getEmail() != null) {
                String deadline = saved.getDeadline() != null
                        ? saved.getDeadline().format(DT_FMT)
                        : "Not set";
                emailService.sendAuctionCreatedEmail(
                        saved.getCreatedBy().getEmail(),
                        saved.getCreatedBy().getName(),
                        saved.getTitle(),
                        deadline);
            }
        } catch (Exception e) {
            log.warn("Failed to send auction creation email for '{}': {}", saved.getTitle(), e.getMessage());
        }

        return saved;
    }

    public List<Auction> getAll() { return auctionRepository.findAll(); }
    public List<Auction> getOpen() { return auctionRepository.findByStatus("OPEN"); }
    public List<Auction> getClosed() { return auctionRepository.findByStatus("CLOSED"); }
    public Auction getById(Long id) { return auctionRepository.findById(id).orElse(null); }

    @Transactional
    public String deleteIfNotStarted(Long id) {
        Auction auction = auctionRepository.findById(id).orElse(null);
        if (auction == null) return "NOT_FOUND";
        if (auction.isStarted()) return "ALREADY_STARTED";
        auctionRepository.deleteById(id);
        return "SUCCESS";
    }

    @Transactional
    public String adminDelete(Long id) {
        Auction auction = auctionRepository.findById(id).orElse(null);
        if (auction == null) return "NOT_FOUND";
        auctionRepository.deleteById(id);
        return "SUCCESS";
    }

    public List<Auction> getByCreatedBy(User user) { return auctionRepository.findByCreatedBy(user); }
    public List<Auction> getOpenByUser(User user) { return auctionRepository.findByCreatedByAndStatus(user, "OPEN"); }
    public List<Auction> getClosedByUser(User user) { return auctionRepository.findByCreatedByAndStatus(user, "CLOSED"); }

    @Transactional
    public String placeBid(Long auctionId, User bidder, Double amount) {

        if (amount == null || amount.isNaN() || amount.isInfinite() || amount <= 0)
            return "BID_TOO_LOW";

        Auction auction = auctionRepository.findByIdForUpdate(auctionId).orElse(null);
        if (auction == null) return "NOT_FOUND";

        if (!"OPEN".equals(auction.getStatus())) return "ALREADY_CLOSED";

        if (auction.getDeadline() != null && LocalDateTime.now().isAfter(auction.getDeadline()))
            return "ALREADY_CLOSED";

        if (auction.getCreatedBy() != null
                && auction.getCreatedBy().getId().equals(bidder.getId()))
            return "OWN_AUCTION";

        if (bidRepository.existsByAuctionIdAndBidderId(auctionId, bidder.getId()))
            return "ALREADY_BID";

        double currentHighest = auction.getCurrentHighestBid() != null ? auction.getCurrentHighestBid() : 0.0;
        double startingPrice = auction.getStartingPrice() != null ? auction.getStartingPrice() : 0.0;
        double minimum = currentHighest > 0 ? currentHighest : startingPrice;
        if (minimum <= 0) minimum = 1.0;

        if (amount <= minimum) return "BID_TOO_LOW";

        try {
            AuctionBid bid = new AuctionBid();
            bid.setAuction(auction);
            bid.setBidder(bidder);
            bid.setBidAmount(amount);
            bidRepository.save(bid);

            auction.setCurrentHighestBid(amount);
            auctionRepository.save(auction);
        } catch (ObjectOptimisticLockingFailureException e) {
            log.warn("Concurrent bid detected on auction {}: {}", auctionId, e.getMessage());
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return "CONCURRENT_BID";
        } catch (DataIntegrityViolationException e) {
            log.warn("Duplicate bid attempt on auction {} by user {}: {}",
                    auctionId, bidder.getId(), e.getMessage());
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return "ALREADY_BID";
        }

        try {
            emailService.sendBidPlacedEmail(bidder.getEmail(), bidder.getName(), auction.getTitle(), amount);
        } catch (Exception e) {
            log.warn("Failed to send bid-placed email to {}: {}", bidder.getEmail(), e.getMessage());
        }

        try {
            if (auction.getCreatedBy() != null && auction.getCreatedBy().getEmail() != null) {
                emailService.sendBidAlertToCreator(
                        auction.getCreatedBy().getEmail(),
                        auction.getCreatedBy().getName(),
                        auction.getTitle(),
                        bidder.getName(),
                        amount);
            }
        } catch (Exception e) {
            log.warn("Failed to send bid-alert email to creator: {}", e.getMessage());
        }

        return "SUCCESS";
    }

    public List<AuctionBid> getBidsForAuction(Long auctionId) {
        return bidRepository.findByAuctionIdOrderByBidAmountDesc(auctionId);
    }

    public List<AuctionBid> getBidsByUser(User user) {
        return bidRepository.findByBidderId(user.getId());
    }
}