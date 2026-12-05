package com.example.moneybook.ledger;

import com.example.moneybook.domain.MoneyTransaction;
import com.example.moneybook.repo.TransactionRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}")
public class TransactionBrowseController {
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final int PAGE_SIZE = 30;
    private final LedgerAccess access;
    private final TransactionRepository transactions;

    public TransactionBrowseController(LedgerAccess access, TransactionRepository transactions) {
        this.access = access;
        this.transactions = transactions;
    }

    enum Order {
        NEWEST, OLDEST, AMOUNT_HIGH, AMOUNT_LOW;

        Sort sort() {
            return switch (this) {
                case NEWEST -> Sort.by(Sort.Direction.DESC, "occurredAt", "id");
                case OLDEST -> Sort.by(Sort.Direction.ASC, "occurredAt", "id");
                case AMOUNT_HIGH -> Sort.by(Sort.Order.desc("amount"), Sort.Order.desc("occurredAt"), Sort.Order.desc("id"));
                case AMOUNT_LOW -> Sort.by(Sort.Order.asc("amount"), Sort.Order.desc("occurredAt"), Sort.Order.desc("id"));
            };
        }
    }

    public record SearchPage(List<MoneyTransaction> items, int page, long total, boolean hasNext) {}
    public record Day(LocalDate date, long income, long expense, int transfers, int count) {}

    @GetMapping("/transactions/search")
    @Transactional(readOnly = true)
    public SearchPage search(@PathVariable Long ledger, Authentication auth,
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                             @RequestParam(required = false) MoneyTransaction.Type type,
                             @RequestParam(required = false) Long categoryId,
                             @RequestParam(required = false) Long paymentMethodId,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "NEWEST") Order order,
                             @RequestParam(defaultValue = "0") int page) {
        access.require(ledger, auth);
        if (page < 0 || page > Integer.MAX_VALUE / PAGE_SIZE) {
            throw new IllegalArgumentException("페이지 번호가 올바르지 않습니다.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("종료일은 시작일보다 빠를 수 없습니다.");
        }
        String keyword = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (keyword.length() > 100) throw new IllegalArgumentException("검색어는 100자까지 입력할 수 있습니다.");
        String literal = "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        Specification<MoneyTransaction> filter = (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            conditions.add(cb.equal(root.get("ledgerId"), ledger));
            conditions.add(cb.isNull(root.get("deletedAt")));
            if (from != null) conditions.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), start(from)));
            if (to != null) conditions.add(cb.lessThan(root.get("occurredAt"), start(to.plusDays(1))));
            if (type != null) conditions.add(cb.equal(root.get("type"), type));
            if (categoryId != null) conditions.add(cb.equal(root.get("categoryId"), categoryId));
            if (paymentMethodId != null) {
                conditions.add(cb.or(cb.equal(root.get("paymentMethodId"), paymentMethodId),
                        cb.equal(root.get("destinationPaymentMethodId"), paymentMethodId),
                        cb.equal(root.get("debitAccountId"), paymentMethodId)));
            }
            if (!keyword.isEmpty()) {
                conditions.add(cb.or(cb.like(cb.lower(root.get("merchant")), literal, '!'),
                        cb.like(cb.lower(root.get("memo")), literal, '!')));
            }
            return cb.and(conditions.toArray(Predicate[]::new));
        };
        var result = transactions.findAll(filter, PageRequest.of(page, PAGE_SIZE, order.sort()));
        return new SearchPage(result.getContent(), result.getNumber(), result.getTotalElements(), result.hasNext());
    }

    @GetMapping("/calendar")
    @Transactional(readOnly = true)
    public List<Day> calendar(@PathVariable Long ledger, @RequestParam YearMonth month, Authentication auth) {
        access.require(ledger, auth);
        var days = new TreeMap<LocalDate, Day>();
        for (var transaction : transactions.inRange(ledger, start(month.atDay(1)), start(month.plusMonths(1).atDay(1)))) {
            var date = transaction.occurredAt.atZoneSameInstant(ZONE).toLocalDate();
            var day = days.getOrDefault(date, new Day(date, 0, 0, 0, 0));
            var updated = switch (transaction.type) {
                case INCOME -> new Day(date, Math.addExact(day.income(), transaction.amount),
                        day.expense(), day.transfers(), day.count() + 1);
                case EXPENSE -> new Day(date, day.income(), Math.addExact(day.expense(), transaction.amount),
                        day.transfers(), day.count() + 1);
                case TRANSFER -> new Day(date, day.income(), Math.addExact(day.expense(), transaction.feeAmount),
                        day.transfers() + 1, day.count() + 1);
            };
            days.put(date, updated);
        }
        return List.copyOf(days.values());
    }

    private static OffsetDateTime start(LocalDate date) {
        return date.atStartOfDay(ZONE).toOffsetDateTime();
    }
}
