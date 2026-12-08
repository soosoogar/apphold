package com.example.moneybook.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "refresh_sessions")
class RefreshSession {
    @Id @Column(length = 64)
    String tokenHash;
    @Column(nullable = false)
    long memberId;
    @Column(nullable = false)
    OffsetDateTime expiresAt;

    protected RefreshSession() {}

    RefreshSession(String tokenHash, long memberId, OffsetDateTime expiresAt) {
        this.tokenHash = tokenHash;
        this.memberId = memberId;
        this.expiresAt = expiresAt;
    }
}
