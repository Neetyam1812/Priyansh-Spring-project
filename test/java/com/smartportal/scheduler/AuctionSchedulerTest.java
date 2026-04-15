package com.smartportal.scheduler;

import com.smartportal.model.*;
import com.smartportal.repository.*;
import com.smartportal.service.EmailService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuctionSchedulerTest {

    @Mock private AuctionRepository    auctionRepository;
    @Mock private TenderRepository     tenderRepository;
    @Mock private AuctionBidRepository auctionBidRepository;
    @Mock private TenderBidRepository  tenderBidRepository;
    @Mock private EmailService         emailService;

    @InjectMocks private AuctionScheduler scheduler;

    private static User makeUser(Long id, String email, String name) {
        User u = new User(); u.setId(id); u.setEmail(email); u.setName(name); return u;
    }

    private static Auction makeExpiredAuction(Long id, User creator) {
        Auction a = new Auction();
        a.setId(id); a.setTitle("Expired Auction " + id);
        a.setStatus("OPEN");
        a.setDeadline(LocalDateTime.now().minusMinutes(5));
        a.setCreatedBy(creator); a.setResultDeclared(false);
        return a;
    }

    private static AuctionBid makeBid(Long id, Auction auction, User bidder, Double amount) {
        AuctionBid b = new AuctionBid();
        b.setId(id); b.setAuction(auction); b.setBidder(bidder); b.setBidAmount(amount);
        return b;
    }

    private static Tender makeExpiredTender(Long id, User creator) {
        Tender t = new Tender();
        t.setId(id); t.setTitle("Expired Tender " + id);
        t.setStatus("OPEN"); t.setDeadline(LocalDateTime.now().minusMinutes(5));
        t.setCreatedBy(creator); t.setResultDeclared(false);
        return t;
    }

    // ── closeExpiredAuctions ──────────────────────────────────────────────────

    @Test
    @DisplayName("closeExpiredAuctions: no expired auctions — nothing saved")
    void closeExpiredAuctions_noExpired_doesNothing() {
        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(Collections.emptyList());
        scheduler.closeExpiredAuctions();
        verify(auctionRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("closeExpiredAuctions: winning bid sets winner, status CLOSED, resultDeclared")
    void closeExpiredAuctions_withWinningBid_setsWinnerAndDeclares() {
        User creator = makeUser(1L, "c@test.com", "Creator");
        User winner  = makeUser(2L, "w@test.com", "Winner");
        Auction auction = makeExpiredAuction(10L, creator);
        AuctionBid winBid = makeBid(100L, auction, winner, 5000.0);

        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(auction));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(Optional.of(winBid));
        when(auctionBidRepository.findByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(List.of(winBid));

        scheduler.closeExpiredAuctions();

        assertEquals("CLOSED", auction.getStatus());
        assertEquals(winner, auction.getWinner());
        assertTrue(auction.isResultDeclared());
        verify(auctionRepository).save(auction);
    }

    @Test
    @DisplayName("closeExpiredAuctions: winner and creator emails sent")
    void closeExpiredAuctions_sendsWinnerAndCreatorEmails() {
        User creator = makeUser(1L, "c@test.com", "Creator");
        User winner  = makeUser(2L, "w@test.com", "Winner");
        Auction auction = makeExpiredAuction(10L, creator);
        AuctionBid winBid = makeBid(100L, auction, winner, 5000.0);

        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(auction));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(Optional.of(winBid));
        when(auctionBidRepository.findByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(List.of(winBid));

        scheduler.closeExpiredAuctions();

        verify(emailService).sendAuctionWinnerEmail(eq("w@test.com"), eq("Winner"), anyString(), eq(5000.0));
        verify(emailService).sendResultToCreator(eq("c@test.com"), eq("Creator"), anyString(), eq("Winner"), eq(5000.0), eq("Auction"));
    }

    @Test
    @DisplayName("closeExpiredAuctions: loser email sent to non-winners only")
    void closeExpiredAuctions_sendsLoserEmailsExcludingWinner() {
        User creator = makeUser(1L, "c@test.com", "Creator");
        User winner  = makeUser(2L, "w@test.com", "Winner");
        User loser   = makeUser(3L, "l@test.com", "Loser");
        Auction auction = makeExpiredAuction(10L, creator);
        AuctionBid winBid  = makeBid(100L, auction, winner, 5000.0);
        AuctionBid loseBid = makeBid(101L, auction, loser,  3000.0);

        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(auction));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(Optional.of(winBid));
        when(auctionBidRepository.findByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(List.of(winBid, loseBid));

        scheduler.closeExpiredAuctions();

        verify(emailService).sendLoserNotification(eq("l@test.com"), eq("Loser"), anyString(), eq("Auction"));
        verify(emailService, never()).sendLoserNotification(eq("w@test.com"), any(), any(), any());
    }

    @Test
    @DisplayName("closeExpiredAuctions: no bids — resultDeclared=true, no winner, no emails")
    void closeExpiredAuctions_noBids_declaresWithoutWinner() {
        User creator = makeUser(1L, "c@test.com", "Creator");
        Auction auction = makeExpiredAuction(10L, creator);

        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(auction));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(Optional.empty());

        scheduler.closeExpiredAuctions();

        assertNull(auction.getWinner());
        assertTrue(auction.isResultDeclared());
        assertEquals("CLOSED", auction.getStatus());
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("closeExpiredAuctions: email failure does not prevent auction from closing")
    void closeExpiredAuctions_emailFails_auctionStillClosed() {
        User creator = makeUser(1L, "c@test.com", "Creator");
        User winner  = makeUser(2L, "w@test.com", "Winner");
        Auction auction = makeExpiredAuction(10L, creator);
        AuctionBid winBid = makeBid(100L, auction, winner, 5000.0);

        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(auction));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(Optional.of(winBid));
        when(auctionBidRepository.findByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(List.of(winBid));
        doThrow(new RuntimeException("SMTP down"))
                .when(emailService).sendAuctionWinnerEmail(any(), any(), any(), any());

        assertDoesNotThrow(() -> scheduler.closeExpiredAuctions());
        assertTrue(auction.isResultDeclared());
        assertEquals("CLOSED", auction.getStatus());
    }

    @Test
    @DisplayName("closeExpiredAuctions: multiple auctions processed independently")
    void closeExpiredAuctions_multipleAuctions_allProcessed() {
        User creator = makeUser(1L, "c@test.com", "C");
        User winner  = makeUser(2L, "w@test.com", "W");
        Auction a1 = makeExpiredAuction(10L, creator);
        Auction a2 = makeExpiredAuction(11L, creator);
        AuctionBid b1 = makeBid(100L, a1, winner, 1000.0);
        AuctionBid b2 = makeBid(101L, a2, winner, 2000.0);

        when(auctionRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(a1, a2));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(10L))
                .thenReturn(Optional.of(b1));
        when(auctionBidRepository.findTopByAuctionIdOrderByBidAmountDesc(11L))
                .thenReturn(Optional.of(b2));
        when(auctionBidRepository.findByAuctionIdOrderByBidAmountDesc(anyLong()))
                .thenReturn(Collections.emptyList());

        scheduler.closeExpiredAuctions();

        assertTrue(a1.isResultDeclared());
        assertTrue(a2.isResultDeclared());
        verify(auctionRepository, times(2)).save(any(Auction.class));
    }

    // ── closeExpiredTenders ───────────────────────────────────────────────────

    @Test
    @DisplayName("closeExpiredTenders: no expired tenders — nothing saved")
    void closeExpiredTenders_noExpired_doesNothing() {
        when(tenderRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(Collections.emptyList());
        scheduler.closeExpiredTenders();
        verify(tenderRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("closeExpiredTenders: lowest bid wins, result declared")
    void closeExpiredTenders_lowestBidWins() {
        User creator = makeUser(1L, "gov@test.com", "Gov");
        User winner  = makeUser(2L, "co@test.com",  "Acme");
        Tender tender = makeExpiredTender(20L, creator);

        TenderBid winBid = new TenderBid();
        winBid.setId(200L); winBid.setTender(tender);
        winBid.setCompany(winner); winBid.setBidAmount(40000.0);

        when(tenderRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(tender));
        when(tenderBidRepository.findTopByTenderIdOrderByBidAmountAsc(20L))
                .thenReturn(Optional.of(winBid));
        when(tenderBidRepository.findByTenderIdOrderByBidAmountAsc(20L))
                .thenReturn(List.of(winBid));

        scheduler.closeExpiredTenders();

        assertEquals("CLOSED", tender.getStatus());
        assertEquals(winner, tender.getWinner());
        assertTrue(tender.isResultDeclared());
    }

    @Test
    @DisplayName("closeExpiredTenders: no bids — closed without winner")
    void closeExpiredTenders_noBids_closedWithoutWinner() {
        User creator = makeUser(1L, "gov@test.com", "Gov");
        Tender tender = makeExpiredTender(20L, creator);

        when(tenderRepository.findByStatusAndDeadlineBeforeAndResultDeclaredFalse(any(), any()))
                .thenReturn(List.of(tender));
        when(tenderBidRepository.findTopByTenderIdOrderByBidAmountAsc(20L))
                .thenReturn(Optional.empty());

        scheduler.closeExpiredTenders();

        assertEquals("CLOSED", tender.getStatus());
        assertNull(tender.getWinner());
        assertTrue(tender.isResultDeclared());
    }
}
