package com.smartportal.repository;

import com.smartportal.model.Tender;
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

public interface TenderRepository extends JpaRepository<Tender, Long> {

    // M-1 FIX: eager fetch createdBy + winner to avoid N+1 on list pages
    @EntityGraph(attributePaths = {"createdBy", "winner"})
    List<Tender> findByStatus(String status);

    // By creator using ID
    List<Tender> findByCreatedById(Long userId);

    // By creator using User object
    @EntityGraph(attributePaths = {"createdBy", "winner"})
    List<Tender> findByCreatedBy(User createdBy);

    // By creator + status
    List<Tender> findByCreatedByAndStatus(User createdBy, String status);

    // Pessimistic lock — serializes tender submissions to prevent stale-read races
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Tender t WHERE t.id = :id")
    Optional<Tender> findByIdForUpdate(@Param("id") Long id);

    // M-4 FIX: Eager fetch createdBy + winner to avoid N+1 during scheduler batch processing
    @EntityGraph(attributePaths = {"createdBy", "winner"})
    List<Tender> findByStatusAndDeadlineBeforeAndResultDeclaredFalse(
            String status,
            LocalDateTime now
    );
}