package com.example.moneybook.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "receipt_records", uniqueConstraints = @UniqueConstraint(columnNames = {"ledger_id", "client_id"}))
public class ReceiptRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "ledger_id", nullable = false)
    public Long ledgerId;
    @Column(name = "client_id", nullable = false)
    public UUID clientId;
    @Column(name = "transaction_id", nullable = false)
    public Long transactionId;
    public String merchant;
    public long amount;
    @Column(nullable = false)
    public OffsetDateTime occurredAt;
    @Column(nullable = false)
    public String source = "RECEIPT";

    protected ReceiptRecord() {}

    public ReceiptRecord(Long ledgerId, UUID clientId, Long transactionId, String merchant,
                         long amount, OffsetDateTime occurredAt) {
        this.ledgerId = ledgerId;
        this.clientId = clientId;
        this.transactionId = transactionId;
        this.merchant = merchant;
        this.amount = amount;
        this.occurredAt = occurredAt;
    }
}
