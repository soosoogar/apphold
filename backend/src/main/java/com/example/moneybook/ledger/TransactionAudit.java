package com.example.moneybook.ledger;

import com.example.moneybook.domain.MoneyTransaction;
import com.example.moneybook.domain.ReceiptRecord;
import com.example.moneybook.repo.CategoryRepository;
import com.example.moneybook.repo.LedgerRepository;
import com.example.moneybook.repo.MemberRepository;
import com.example.moneybook.repo.PaymentMethodRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;

@Component
class TransactionAudit {
    enum Operation { CREATE, UPDATE, DELETE, ATTACH }
    record Reference(Long id, String name) {}
    record Snapshot(String type, long amount, Instant occurredAt, String merchant, String memo,
                    Reference category, Reference payment, Reference destination, Reference debitAccount,
                    long fee, String source) {}
    record Attachment(long id, String source, String merchant, long amount, Instant occurredAt) {}
    record Event(long id, long transactionId, Long actorId, String actorName, Operation operation,
                 OffsetDateTime recordedAt, Snapshot before, Snapshot after, Attachment attachment) {}
    record Page(List<Event> items, Long nextBefore) {}
    private static final int PAGE_SIZE = 20;

    private final LedgerRepository ledgers;
    private final MemberRepository members;
    private final CategoryRepository categories;
    private final PaymentMethodRepository payments;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    TransactionAudit(LedgerRepository ledgers, MemberRepository members, CategoryRepository categories,
                     PaymentMethodRepository payments, JdbcTemplate jdbc, ObjectMapper json) {
        this.ledgers = ledgers;
        this.members = members;
        this.categories = categories;
        this.payments = payments;
        this.jdbc = jdbc;
        this.json = json;
    }

    Snapshot capture(MoneyTransaction transaction) {
        if (!ledgers.findById(transaction.ledgerId).orElseThrow().shared) return null;
        var category = transaction.categoryId == null ? null : new Reference(transaction.categoryId,
            categories.findByIdAndLedgerId(transaction.categoryId, transaction.ledgerId).map(c -> c.name).orElse(null));
        return new Snapshot(transaction.type.name(), transaction.amount, transaction.occurredAt.toInstant(),
            transaction.merchant, transaction.memo, category, payment(transaction.ledgerId, transaction.paymentMethodId),
            payment(transaction.ledgerId, transaction.destinationPaymentMethodId),
            payment(transaction.ledgerId, transaction.debitAccountId), transaction.feeAmount, transaction.source);
    }

    void created(MoneyTransaction transaction, Authentication auth) {
        var after = capture(transaction);
        if (after != null) write(transaction, auth, Operation.CREATE, null, after, null);
    }

    void updated(MoneyTransaction transaction, Authentication auth, Snapshot before) {
        if (before == null) return;
        var after = capture(transaction);
        if (!before.equals(after)) write(transaction, auth, Operation.UPDATE, before, after, null);
    }

    void deleted(MoneyTransaction transaction, Authentication auth, Snapshot before) {
        if (before != null) write(transaction, auth, Operation.DELETE, before, null, null);
    }

    void attached(MoneyTransaction transaction, Authentication auth, ReceiptRecord receipt) {
        var after = capture(transaction);
        if (after != null) write(transaction, auth, Operation.ATTACH, null, after,
            new Attachment(receipt.id, receipt.source, receipt.merchant, receipt.amount, receipt.occurredAt.toInstant()));
    }

    private Reference payment(Long ledger, Long id) {
        return id == null ? null : new Reference(id, payments.findByIdAndLedgerId(id, ledger).map(p -> p.name).orElse(null));
    }

    private void write(MoneyTransaction transaction, Authentication auth, Operation operation,
                       Snapshot before, Snapshot after, Attachment attachment) {
        Long actor = auth == null ? null : (Long) auth.getPrincipal();
        var name = actor == null ? "자동 반복 거래" : members.findById(actor).orElseThrow().nickname;
        jdbc.update("""
            insert into shared_transaction_audit
                (ledger_id,transaction_id,actor_id,actor_name,operation,before_state,after_state,attachment)
            values (?,?,?,?,?,cast(? as jsonb),cast(? as jsonb),cast(? as jsonb))
            """, transaction.ledgerId, transaction.id, actor, name, operation.name(),
            encode(before), encode(after), encode(attachment));
    }

    Page list(Long ledger, Long before) {
        var entries = jdbc.query("""
            select id,transaction_id,actor_id,actor_name,operation,recorded_at,before_state,after_state,attachment
            from shared_transaction_audit where ledger_id=? and id<?
            order by id desc limit ?
            """, (row, n) -> new Event(row.getLong("id"), row.getLong("transaction_id"), row.getObject("actor_id", Long.class),
                row.getString("actor_name"), Operation.valueOf(row.getString("operation")),
                row.getObject("recorded_at", OffsetDateTime.class), decode(row.getString("before_state"), Snapshot.class),
                decode(row.getString("after_state"), Snapshot.class), decode(row.getString("attachment"), Attachment.class)),
            ledger, before == null ? Long.MAX_VALUE : before, PAGE_SIZE + 1);
        var page = List.copyOf(entries.subList(0, Math.min(entries.size(), PAGE_SIZE)));
        return new Page(page, entries.size() > PAGE_SIZE ? page.getLast().id() : null);
    }

    private String encode(Object value) {
        if (value == null) return null;
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("감사 로그를 기록하지 못했습니다.", e);
        }
    }

    private <T> T decode(String value, Class<T> type) {
        if (value == null) return null;
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("감사 로그를 읽지 못했습니다.", e);
        }
    }
}

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}/transaction-audit")
class TransactionAuditController {
    private final LedgerAccess access;
    private final TransactionAudit audit;

    TransactionAuditController(LedgerAccess access, TransactionAudit audit) {
        this.access = access;
        this.audit = audit;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public TransactionAudit.Page list(@PathVariable Long ledger, @RequestParam(required = false) Long before,
                                      Authentication auth) {
        if (!access.require(ledger, auth).shared) throw new NoSuchElementException("공유 가계부를 찾을 수 없습니다.");
        return audit.list(ledger, before);
    }
}
