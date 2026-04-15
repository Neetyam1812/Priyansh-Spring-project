package com.smartportal.repository;

import com.smartportal.model.Auction;
import com.smartportal.model.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AuctionRepository extends JpaRepository<Auction, Long> {

    // M-1 FIX: eager fetch createdBy + winner to avoid N+1 on list pages
    @EntityGraph(attributePaths = {"createdBy", "winner"})
    List<Auction> findByStatus(String status);

    // By creator using ID
    List<Auction> findByCreatedById(Long userId);

    // By creator using User object
    @EntityGraph(attributePaths = {"createdBy", "winner"})
    List<Auction> findByCreatedBy(User createdBy);

    // By creator + status
    List<Auction> findByCreatedByAndStatus(User createdBy, String status);

    // H-3 FIX: Pessimistic lock — serializes bid placement to prevent stale-read races
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Auction a WHERE a.id = :id")
    Optional<Auction> findByIdForUpdate(@Param("id") Long id);

    // M-4 FIX: Eager fetch createdBy + winner to avoid N+1 during scheduler batch processing
    @EntityGraph(attributePaths = {"createdBy", "winner"})
    List<Auction> findByStatusAndDeadlineBeforeAndResultDeclaredFalse(String status, LocalDateTime now);
}