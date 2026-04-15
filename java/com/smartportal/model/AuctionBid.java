package com.smartportal.model;

import jakarta.persistence.*;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import java.time.LocalDateTime;

// C-1 FIX: Unique constraint prevents duplicate bids from race conditions
@Entity
@Table(name = "auction_bids", uniqueConstraints = {
	@UniqueConstraint(columnNames = {"auction_id", "bidder_id"})
})
public class AuctionBid {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "auction_id", nullable = false)
	private Auction auction;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "bidder_id", nullable = false)
	@NotFound(action = NotFoundAction.IGNORE)
	private User bidder;

	@Column(nullable = false)
	private Double bidAmount;

	private LocalDateTime bidTime;

	// H-5 FIX: Bid outcome status — mirrors TenderBid's PENDING/ACCEPTED/REJECTED pattern
	// PENDING = auction still open, WON = highest bidder, LOST = outbid
	private String status = "PENDING";

	@jakarta.persistence.PrePersist
	public void prePersist() {
		if (this.bidTime == null)
			this.bidTime = LocalDateTime.now();
	}

	public Long getId() {
		return id;
	}

	public void setId(Long id) {
		this.id = id;
	}

	public Auction getAuction() {
		return auction;
	}

	public void setAuction(Auction auction) {
		this.auction = auction;
	}

	public User getBidder() {
		return bidder;
	}

	public void setBidder(User bidder) {
		this.bidder = bidder;
	}

	public Double getBidAmount() {
		return bidAmount;
	}

	public void setBidAmount(Double bidAmount) {
		this.bidAmount = bidAmount;
	}

	public LocalDateTime getBidTime() {
		return bidTime;
	}

	public void setBidTime(LocalDateTime bidTime) {
		this.bidTime = bidTime;
	}

	public String getStatus() {
		return status;
	}

	public void setStatus(String status) {
		this.status = status;
	}

}