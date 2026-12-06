package com.example.moneybook.ledger;

import com.example.moneybook.domain.Category;
import com.example.moneybook.domain.MoneyTransaction;
import com.example.moneybook.repo.CategoryRepository;
import com.example.moneybook.repo.TransactionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}")
public class PlanningController {
    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private final LedgerAccess access;
    private final CategoryRepository categories;
    private final TransactionRepository transactions;
    private final JdbcTemplate jdbc;

    public PlanningController(LedgerAccess access, CategoryRepository categories,
                              TransactionRepository transactions, JdbcTemplate jdbc) {
        this.access = access;
        this.categories = categories;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    public record BudgetInput(Long categoryId, @Positive long amount, @Min(51) @Max(99) int warningPercent) {}
    public record Budget(Long categoryId, String name, long amount, long used, int warningPercent) {}
    public record CategorySpending(String name, long amount) {}
    public record MonthlySpending(String month, long amount) {}
    public record Spending(long total, long previous, List<CategorySpending> categories,
                           List<MonthlySpending> trend, List<Long> weekdays, List<Long> hours) {}

    @PutMapping("/budgets/{month}")
    @Transactional
    public void saveBudget(@PathVariable Long ledger, @PathVariable YearMonth month,
                           @Valid @RequestBody BudgetInput input, Authentication auth) {
        access.lock(ledger, auth);
        if (input.categoryId() != null) {
            categories.findByIdAndLedgerId(input.categoryId(), ledger)
                    .filter(c -> c.type == Category.Type.EXPENSE && c.active)
                    .orElseThrow(() -> new IllegalArgumentException("가계부의 지출 카테고리를 선택하세요."));
        }
        long scope = input.categoryId() == null ? 0 : input.categoryId();
        int changed = jdbc.update("""
                update monthly_budgets set amount=?, warning_percent=?
                where ledger_id=? and budget_month=? and scope_id=?
                """, input.amount(), input.warningPercent(), ledger, month.toString(), scope);
        if (changed == 0) jdbc.update("""
                insert into monthly_budgets(ledger_id,budget_month,scope_id,amount,warning_percent)
                values (?,?,?,?,?)
                """, ledger, month.toString(), scope, input.amount(), input.warningPercent());
    }

    @GetMapping("/budgets/{month}/status")
    @Transactional(readOnly = true)
    public List<Budget> budgets(@PathVariable Long ledger, @PathVariable YearMonth month, Authentication auth) {
        access.require(ledger, auth);
        Map<Long, Long> amounts = new HashMap<>();
        for (var transaction : range(ledger, month, month.plusMonths(1))) {
            if (transaction.type != MoneyTransaction.Type.EXPENSE) continue;
            amounts.merge(0L, transaction.amount, Math::addExact);
            if (transaction.categoryId != null) amounts.merge(transaction.categoryId, transaction.amount, Math::addExact);
        }
        return jdbc.query("""
                select b.*, c.name from monthly_budgets b
                left join categories c on c.id=b.scope_id and c.ledger_id=b.ledger_id
                where b.ledger_id=? and b.budget_month=? order by b.scope_id
                """, (rs, index) -> {
            long scope = rs.getLong("scope_id");
            return new Budget(scope == 0 ? null : scope, scope == 0 ? "월 전체" : rs.getString("name"),
                    rs.getLong("amount"), amounts.getOrDefault(scope, 0L), rs.getInt("warning_percent"));
        }, ledger, month.toString());
    }

    @GetMapping("/analytics")
    @Transactional(readOnly = true)
    public Spending analytics(@PathVariable Long ledger, @RequestParam YearMonth month,
                              @RequestParam(defaultValue = "6") int months, Authentication auth) {
        access.require(ledger, auth);
        if (months != 6 && months != 12) throw new IllegalArgumentException("6개월 또는 12개월을 선택하세요.");
        YearMonth first = month.minusMonths(months - 1);
        Map<YearMonth, Long> monthly = new LinkedHashMap<>();
        Map<Long, Long> breakdown = new HashMap<>();
        long[] weekdays = new long[7], weekdayCounts = new long[7], hours = new long[24];
        for (int i = 0; i < months; i++) monthly.put(first.plusMonths(i), 0L);
        for (int i = 1; i <= month.lengthOfMonth(); i++) weekdayCounts[month.atDay(i).getDayOfWeek().ordinal()]++;
        for (var transaction : range(ledger, first, month.plusMonths(1))) {
            long value = switch (transaction.type) {
                case EXPENSE -> transaction.amount;
                case TRANSFER -> transaction.feeAmount;
                case INCOME -> 0;
            };
            if (value == 0) continue;
            var occurred = transaction.occurredAt.atZoneSameInstant(ZONE);
            var period = YearMonth.from(occurred);
            monthly.merge(period, value, Math::addExact);
            if (period.equals(month)) {
                Long category = transaction.type == MoneyTransaction.Type.TRANSFER ? Long.valueOf(-1) : transaction.categoryId;
                breakdown.merge(category == null ? 0L : category, value, Math::addExact);
                int weekday = occurred.getDayOfWeek().ordinal();
                weekdays[weekday] = Math.addExact(weekdays[weekday], value);
                hours[occurred.getHour()] = Math.addExact(hours[occurred.getHour()], value);
            }
        }
        var groups = breakdown.entrySet().stream()
                .map(entry -> new CategorySpending(categoryName(ledger, entry.getKey()), entry.getValue()))
                .sorted(Comparator.comparingLong(CategorySpending::amount).reversed().thenComparing(CategorySpending::name))
                .toList();
        var trend = monthly.entrySet().stream().map(e -> new MonthlySpending(e.getKey().toString(), e.getValue())).toList();
        for (int i = 0; i < weekdays.length; i++) weekdays[i] /= weekdayCounts[i];
        for (int i = 0; i < hours.length; i++) hours[i] /= month.lengthOfMonth();
        return new Spending(monthly.get(month), monthly.get(month.minusMonths(1)), groups, trend,
                Arrays.stream(weekdays).boxed().toList(), Arrays.stream(hours).boxed().toList());
    }

    private String categoryName(Long ledger, long id) {
        if (id == -1) return "이체 수수료";
        if (id == 0) return "미분류";
        return categories.findByIdAndLedgerId(id, ledger).map(c -> c.name).orElse("미분류");
    }

    private List<MoneyTransaction> range(Long ledger, YearMonth start, YearMonth end) {
        return transactions.inRange(ledger, start.atDay(1).atStartOfDay(ZONE).toOffsetDateTime(),
                end.atDay(1).atStartOfDay(ZONE).toOffsetDateTime());
    }
}
