package com.example.moneybook.repo;

import com.example.moneybook.domain.ReceiptRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface ReceiptRepository extends JpaRepository<ReceiptRecord, Long> {
    Optional<ReceiptRecord> findByLedgerIdAndClientId(Long ledgerId, UUID clientId);
}
