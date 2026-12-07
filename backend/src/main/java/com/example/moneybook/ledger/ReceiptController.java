package com.example.moneybook.ledger;

import com.example.moneybook.domain.*;
import com.example.moneybook.repo.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}/receipts")
public class ReceiptController {
    private final LedgerAccess access;
    private final LedgerRepository ledgers;
    private final ReceiptRepository receipts;
    private final TransactionRepository transactions;
    private final PaymentMethodRepository payments;
    private final TransactionController transactionController;

    public ReceiptController(LedgerAccess access, LedgerRepository ledgers, ReceiptRepository receipts,
                             TransactionRepository transactions, PaymentMethodRepository payments,
                             TransactionController transactionController) {
        this.access = access;
        this.ledgers = ledgers;
        this.receipts = receipts;
        this.transactions = transactions;
        this.payments = payments;
        this.transactionController = transactionController;
    }

    public record Details(@Positive long amount, @NotNull OffsetDateTime occurredAt,
                          @Size(max = 100) String merchant, Long paymentMethodId) {}
    public record Confirm(@NotNull UUID clientId, @NotNull @Valid Details details,
                          Long categoryId, Long existingTransactionId, Source source, boolean checkBeforeCreate) {}
    public enum Source { RECEIPT, CARD_ALERT, CSV_IMPORT }
    public record Candidate(Long id, long amount, OffsetDateTime occurredAt, String merchant,
                            String paymentName, int score) {}

    @PostMapping("/candidates")
    public List<Candidate> candidates(@PathVariable Long ledger, @Valid @RequestBody Details details,
                                      Authentication auth) {
        access.require(ledger, auth);
        return findCandidates(ledger, details);
    }

    private List<Candidate> findCandidates(Long ledger, Details details) {
        var merchant = normalize(details.merchant());
        return transactions.inRange(ledger, details.occurredAt().minusMinutes(5),
                        details.occurredAt().plusMinutes(5).plusNanos(1)).stream()
                .filter(t -> t.type == MoneyTransaction.Type.EXPENSE && t.amount == details.amount())
                .map(t -> payments.findByIdAndLedgerId(t.paymentMethodId, ledger)
                        .filter(p -> p.type == PaymentMethod.Type.CREDIT_CARD || p.type == PaymentMethod.Type.DEBIT_CARD)
                        .map(p -> new Candidate(t.id, t.amount, t.occurredAt, t.merchant, p.name,
                                65 + (!merchant.isEmpty() && merchant.equals(normalize(t.merchant)) ? 20 : 0)
                                   + (p.id.equals(details.paymentMethodId()) ? 15 : 0)))
                        .orElse(null))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(Candidate::score).reversed())
                .limit(20).toList();
    }

    @PostMapping
    @Transactional
    public ReceiptRecord confirm(@PathVariable Long ledger, @Valid @RequestBody Confirm request,
                                 Authentication auth) {
        access.require(ledger, auth);
        ledgers.lock(ledger).orElseThrow();
        var previous = receipts.findByLedgerIdAndClientId(ledger, request.clientId());
        if (previous.isPresent()) return previous.get();

        var d = request.details();
        var source = request.source() == null ? Source.RECEIPT : request.source();
        Long transactionId = request.existingTransactionId();
        if (transactionId == null) {
            if (d.paymentMethodId() == null || request.categoryId() == null) {
                throw new IllegalArgumentException("카테고리와 결제수단을 선택하세요.");
            }
            if (request.checkBeforeCreate() && !findCandidates(ledger, d).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "기존 카드 거래를 확인하세요.");
            }
            var t = transactionController.addToLockedLedger(ledger, new TransactionController.Request(
                    MoneyTransaction.Type.EXPENSE, d.amount(), d.occurredAt(), request.categoryId(),
                    d.paymentMethodId(), d.merchant(), null));
            t.source = source.name();
            transactionId = t.id;
        } else if (findCandidates(ledger, d).stream().noneMatch(c -> c.id().equals(request.existingTransactionId()))) {
            throw new IllegalArgumentException("연결할 카드 거래를 다시 확인하세요.");
        }
        var record = new ReceiptRecord(ledger, request.clientId(), transactionId,
                d.merchant(), d.amount(), d.occurredAt());
        record.source = source.name();
        return receipts.save(record);
    }

    private static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
