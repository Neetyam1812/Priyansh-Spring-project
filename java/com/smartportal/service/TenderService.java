package com.smartportal.service;

import com.smartportal.model.*;
import com.smartportal.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class TenderService {

    private static final Logger log = LoggerFactory.getLogger(TenderService.class);

    private final TenderRepository tenderRepository;
    private final TenderBidRepository bidRepository;
    private final EmailService emailService;

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd MMM yyyy");

    public TenderService(TenderRepository tenderRepository,
            TenderBidRepository bidRepository,
            EmailService emailService) {
        this.tenderRepository = tenderRepository;
        this.bidRepository = bidRepository;
        this.emailService = emailService;
    }

    @Transactional
    public Tender save(Tender tender) {
        return save(tender, false);
    }

    /**
     * Save tender with optional admin bypass.
     * BUG-05 FIX: When updating (id != null), fetch the existing entity and merge
     * only the form-editable fields. Prevents winner, resultDeclared, resultDeclaredAt,
     * createdAt, and bids from being wiped by a null-filled @ModelAttribute object.
     */
    @Transactional
    public Tender save(Tender tender, boolean isAdmin) {

        boolean isNew = (tender.getId() == null);

        if (!isNew) {
            // BUG-05 FIX: Fetch existing record and merge only editable fields
            Tender existing = tenderRepository.findById(tender.getId())
                    .orElseThrow(() -> new IllegalArgumentException("Tender not found: " + tender.getId()));

            if (!isAdmin && existing.isStarted()) {
                throw new IllegalStateException("Cannot edit a tender that has already started.");
            }

            // Copy only form-editable fields
            existing.setTitle(tender.getTitle());
            existing.setDescription(tender.getDescription());
            existing.setCategory(tender.getCategory());
            existing.setStartDate(tender.getStartDate());
            existing.setEndDate(tender.getEndDate());
            existing.setEstimatedBudget(tender.getEstimatedBudget());

            // Validate duration
            if (existing.getStartDate() != null && existing.getEndDate() != null) {
                long days = ChronoUnit.DAYS.between(existing.getStartDate(), existing.getEndDate());
                if (days < 7) {
                    throw new IllegalArgumentException("Tender duration must be at least 1 week (7 days).");
                }
            }

            if (existing.getEndDate() != null) {
                existing.setDeadline(existing.getEndDate().atTime(LocalTime.MAX));
            }

            return tenderRepository.save(existing);
        }

        // ── New tender ────────────────────────────────────────────────────────
        if (tender.getStartDate() != null && tender.getEndDate() != null) {
            long days = ChronoUnit.DAYS.between(tender.getStartDate(), tender.getEndDate());
            if (days < 7) {
                throw new IllegalArgumentException("Tender duration must be at least 1 week (7 days).");
            }
        }

        if (tender.getEndDate() != null) {
            tender.setDeadline(tender.getEndDate().atTime(LocalTime.MAX));
        }

        Tender saved = tenderRepository.save(tender);

        try {
            if (saved.getCreatedBy() != null && saved.getCreatedBy().getEmail() != null) {
                String deadline = saved.getEndDate() != null
                        ? saved.getEndDate().format(DT_FMT)
                        : "Not set";
                emailService.sendTenderCreatedEmail(
                        saved.getCreatedBy().getEmail(),
                        saved.getCreatedBy().getName(),
                        saved.getTitle(),
                        deadline);
            }
        } catch (Exception e) {
            log.warn("Failed to send tender creation email for '{}': {}", saved.getTitle(), e.getMessage());
        }

        return saved;
    }

    public List<Tender> getAll() { return tenderRepository.findAll(); }
    public List<Tender> getOpen() { return tenderRepository.findByStatus("OPEN"); }
    public List<Tender> getClosed() { return tenderRepository.findByStatus("CLOSED"); }
    public Tender getById(Long id) { return tenderRepository.findById(id).orElse(null); }

    @Transactional
    public String deleteIfNotStarted(Long id) {
        Tender tender = tenderRepository.findById(id).orElse(null);
        if (tender == null) return "NOT_FOUND";
        if (tender.isStarted()) return "ALREADY_STARTED";
        tenderRepository.deleteById(id);
        return "SUCCESS";
    }

    @Transactional
    public String adminDelete(Long id) {
        Tender tender = tenderRepository.findById(id).orElse(null);
        if (tender == null) return "NOT_FOUND";
        tenderRepository.deleteById(id);
        return "SUCCESS";
    }

    public List<Tender> getByCreatedBy(User user) { return tenderRepository.findByCreatedBy(user); }
    public List<Tender> getOpenByUser(User user) { return tenderRepository.findByCreatedByAndStatus(user, "OPEN"); }
    public List<Tender> getClosedByUser(User user) { return tenderRepository.findByCreatedByAndStatus(user, "CLOSED"); }

    @Transactional
    public String fillTender(Long tenderId, User company, Double amount,
            String proposal, String documentPath) {

        if (amount == null || amount.isNaN() || amount.isInfinite() || amount <= 0)
            return "INVALID_AMOUNT";

        Tender tender = tenderRepository.findByIdForUpdate(tenderId).orElse(null);
        if (tender == null) return "NOT_FOUND";

        if (!"OPEN".equals(tender.getStatus())) return "ALREADY_CLOSED";

        if (tender.getDeadline() != null && LocalDateTime.now().isAfter(tender.getDeadline()))
            return "ALREADY_CLOSED";

        if (tender.getCreatedBy() != null
                && tender.getCreatedBy().getId().equals(company.getId()))
            return "OWN_TENDER";

        if (bidRepository.existsByTenderIdAndCompanyId(tenderId, company.getId()))
            return "ALREADY_SUBMITTED";

        if (tender.getEstimatedBudget() != null && amount > tender.getEstimatedBudget()) {
            return "EXCEEDS_BUDGET";
        }

        TenderBid bid = new TenderBid();
        bid.setTender(tender);
        bid.setCompany(company);
        bid.setBidAmount(amount);
        bid.setProposal(proposal);
        bid.setDocumentPath(documentPath);

        try {
            bidRepository.save(bid);
        } catch (DataIntegrityViolationException e) {
            log.warn("Duplicate tender submission for tender {} by company {}: {}",
                    tenderId, company.getId(), e.getMessage());
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return "ALREADY_SUBMITTED";
        }

        try {
            emailService.sendTenderSubmittedEmail(
                    company.getEmail(), company.getName(), tender.getTitle(), amount);
        } catch (Exception e) {
            log.warn("Failed to send tender-submitted email to {}: {}", company.getEmail(), e.getMessage());
        }

        try {
            if (tender.getCreatedBy() != null && tender.getCreatedBy().getEmail() != null) {
                emailService.sendTenderAlertToCreator(
                        tender.getCreatedBy().getEmail(),
                        tender.getCreatedBy().getName(),
                        tender.getTitle(),
                        company.getName(),
                        amount);
            }
        } catch (Exception e) {
            log.warn("Failed to send tender-alert email to creator: {}", e.getMessage());
        }

        return "SUCCESS";
    }

    public List<TenderBid> getBidsForTender(Long tenderId) {
        return bidRepository.findByTenderIdOrderByBidAmountAsc(tenderId);
    }

    public List<TenderBid> getBidsByCompany(User user) {
        return bidRepository.findByCompanyId(user.getId());
    }
}