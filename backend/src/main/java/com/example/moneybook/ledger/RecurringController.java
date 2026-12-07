package com.example.moneybook.ledger;

import com.example.moneybook.domain.MoneyTransaction;
import com.example.moneybook.domain.PaymentMethod;
import com.example.moneybook.repo.CategoryRepository;
import com.example.moneybook.repo.LedgerRepository;
import com.example.moneybook.repo.PaymentMethodRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}/recurring-rules")
public class RecurringController {
    enum Cadence { WEEKLY, MONTHLY, YEARLY, CUSTOM }
    enum Mode { AUTO, CONFIRM }

    record Input(@NotNull MoneyTransaction.Type type, @Positive long amount, @NotNull Long categoryId,
                 @NotNull Long paymentId, @NotBlank @Size(max = 100) String title, @NotNull Cadence cadence,
                 @Min(1) @Max(366) int intervalDays, @NotNull LocalDate start, LocalDate end, @NotNull Mode mode) {}
    record Rule(Long id, Long ledgerId, MoneyTransaction.Type type, long amount, Long categoryId, Long paymentId,
                String title, Cadence cadence, int intervalDays, LocalDate anchor, LocalDate nextDate,
                LocalDate end, Mode mode, boolean active) {}
    record State(@NotNull Boolean active) {}
    record Confirm(@NotNull LocalDate date) {}

    private final LedgerAccess access;
    private final RecurringExecution execution;
    private final CategoryRepository categories;
    private final PaymentMethodRepository payments;
    private final JdbcTemplate jdbc;

    public RecurringController(LedgerAccess access, RecurringExecution execution, CategoryRepository categories,
                               PaymentMethodRepository payments, JdbcTemplate jdbc) {
        this.access = access;
        this.execution = execution;
        this.categories = categories;
        this.payments = payments;
        this.jdbc = jdbc;
    }

    @GetMapping
    public List<Rule> list(@PathVariable Long ledger, Authentication auth) {
        access.require(ledger, auth);
        return execution.rules(ledger);
    }

    @PostMapping
    @Transactional
    public void add(@PathVariable Long ledger, @Valid @RequestBody Input input, Authentication auth) {
        access.lock(ledger, auth);
        validate(ledger, input);
        jdbc.update("""
                insert into recurring_rules
                (ledger_id,transaction_type,amount,category_id,payment_id,title,cadence,interval_days,
                 anchor_date,next_date,end_date,mode,active) values (?,?,?,?,?,?,?,?,?,?,?,?,true)
                """, ledger, input.type().name(), input.amount(), input.categoryId(), input.paymentId(),
                input.title().trim(), input.cadence().name(), input.intervalDays(), input.start(), input.start(), input.end(),
                input.mode().name());
    }

    @PatchMapping("/{id}")
    @Transactional
    public void state(@PathVariable Long ledger, @PathVariable Long id, @Valid @RequestBody State state, Authentication auth) {
        access.lock(ledger, auth);
        var rule = execution.rule(ledger, id);
        if (state.active() && rule.end() != null && rule.nextDate().isAfter(rule.end())) {
            throw new IllegalArgumentException("종료된 반복 거래입니다.");
        }
        jdbc.update("update recurring_rules set active=? where id=? and ledger_id=?", state.active(), id, ledger);
    }

    private void validate(Long ledger, Input input) {
        if (input.type() == MoneyTransaction.Type.TRANSFER ||
                input.end() != null && input.end().isBefore(input.start())) {
            throw new IllegalArgumentException("수입·지출 유형과 종료일을 확인하세요.");
        }
        categories.findByIdAndLedgerId(input.categoryId(), ledger)
                .filter(c -> c.active && c.type.name().equals(input.type().name()))
                .orElseThrow(() -> new IllegalArgumentException("거래 유형에 맞는 카테고리를 선택하세요."));
        payments.findByIdAndLedgerId(input.paymentId(), ledger)
                .filter(p -> p.active && (p.type != PaymentMethod.Type.DEBIT_CARD || p.linkedAccountId != null))
                .orElseThrow(() -> new IllegalArgumentException("사용 가능한 결제수단을 선택하세요."));
    }

    @PutMapping("/{id}")
    @Transactional
    public void edit(@PathVariable Long ledger, @PathVariable Long id, @Valid @RequestBody Input input, Authentication auth) {
        access.lock(ledger, auth);
        var previous = execution.rule(ledger, id);
        validate(ledger, input);
        boolean generated = Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from recurring_occurrences where rule_id=?)", Boolean.class, id));
        if (generated && !previous.anchor().equals(input.start())) {
            throw new IllegalArgumentException("이미 등록된 회차가 있는 규칙의 시작일은 변경할 수 없습니다.");
        }
        var next = generated ? previous.nextDate() : input.start();
        boolean active = previous.active() && (input.end() == null || !next.isAfter(input.end()));
        jdbc.update("""
                update recurring_rules set transaction_type=?,amount=?,category_id=?,payment_id=?,title=?,
                cadence=?,interval_days=?,anchor_date=?,next_date=?,end_date=?,mode=?,active=? where id=?
                """, input.type().name(),input.amount(),input.categoryId(),input.paymentId(),input.title().trim(),
                input.cadence().name(),input.intervalDays(),input.start(),next,input.end(),input.mode().name(),active,id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable Long ledger, @PathVariable Long id, Authentication auth) {
        access.lock(ledger, auth);
        jdbc.update("update recurring_rules set active=false,deleted_at=current_timestamp where id=? and ledger_id=? and deleted_at is null",
                id, ledger);
    }

    @PostMapping("/{id}/confirm")
    public void confirm(@PathVariable Long ledger, @PathVariable Long id, @Valid @RequestBody Confirm input, Authentication auth) {
        execution.run(ledger, id, input.date(), Mode.CONFIRM, auth);
    }
}

@Component
class RecurringExecution {
    private final LedgerRepository ledgers;
    private final TransactionController transactions;
    private final JdbcTemplate jdbc;
    private final LedgerAccess access;
    private final TransactionAudit audit;

    RecurringExecution(LedgerRepository ledgers, TransactionController transactions, JdbcTemplate jdbc,
                       LedgerAccess access, TransactionAudit audit) {
        this.ledgers = ledgers;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    List<RecurringController.Rule> rules(Long ledger) {
        return jdbc.query("select * from recurring_rules where ledger_id=? and deleted_at is null order by active desc,next_date,id",
                RecurringExecution::map, ledger);
    }

    RecurringController.Rule rule(Long ledger, Long id) {
        return jdbc.query("select * from recurring_rules where ledger_id=? and id=? and deleted_at is null", RecurringExecution::map, ledger, id)
                .stream().findFirst().orElseThrow(() -> new NoSuchElementException("반복 규칙을 찾을 수 없습니다."));
    }

    private static RecurringController.Rule map(java.sql.ResultSet rs, int index) throws java.sql.SQLException {
        return new RecurringController.Rule(rs.getLong("id"), rs.getLong("ledger_id"),
                MoneyTransaction.Type.valueOf(rs.getString("transaction_type")), rs.getLong("amount"),
                rs.getLong("category_id"), rs.getLong("payment_id"), rs.getString("title"),
                RecurringController.Cadence.valueOf(rs.getString("cadence")), rs.getInt("interval_days"),
                rs.getObject("anchor_date", LocalDate.class), rs.getObject("next_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), RecurringController.Mode.valueOf(rs.getString("mode")),
                rs.getBoolean("active"));
    }

    @Transactional
    public void run(Long ledger, Long id, LocalDate date, RecurringController.Mode mode, Authentication auth) {
        if (auth == null) ledgers.lock(ledger).orElseThrow();
        else access.lock(ledger, auth);
        var rule = rule(ledger, id);
        if (rule.mode() != mode) throw new IllegalArgumentException("반복 거래 등록 방식을 확인하세요.");
        Integer created = jdbc.queryForObject(
                "select count(*) from recurring_occurrences where rule_id=? and occurrence_date=?", Integer.class, id, date);
        if (created != null && created > 0) return;
        if (!rule.active() || !rule.nextDate().equals(date) || date.isAfter(LocalDate.now(PlanningController.ZONE))
                || rule.end() != null && date.isAfter(rule.end())) {
            throw new IllegalArgumentException("아직 등록할 수 없는 회차입니다.");
        }
        var request = new TransactionController.Request(rule.type(), rule.amount(),
                date.atStartOfDay(PlanningController.ZONE).toOffsetDateTime(), rule.categoryId(), rule.paymentId(),
                rule.title(), null);
        var transaction = transactions.addToLockedLedger(ledger, request);
        transaction.source = "RECURRING";
        audit.created(transaction, auth);
        jdbc.update("insert into recurring_occurrences(rule_id,occurrence_date,transaction_id) values(?,?,?)",
                id, date, transaction.id);
        LocalDate next = switch (rule.cadence()) {
            case WEEKLY -> date.plusWeeks(1);
            case CUSTOM -> date.plusDays(rule.intervalDays());
            case MONTHLY -> onAnchor(YearMonth.from(date).plusMonths(1), rule.anchor());
            case YEARLY -> onAnchor(YearMonth.from(date).plusYears(1), rule.anchor());
        };
        jdbc.update("update recurring_rules set next_date=?,active=? where id=?",
                next, rule.end() == null || !next.isAfter(rule.end()), id);
    }

    private static LocalDate onAnchor(YearMonth month, LocalDate anchor) {
        return month.atDay(Math.min(anchor.getDayOfMonth(), month.lengthOfMonth()));
    }
}

@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.recurring.enabled", matchIfMissing = true)
class RecurringSchedule {
    private final RecurringExecution execution;
    private final JdbcTemplate jdbc;

    RecurringSchedule(RecurringExecution execution, JdbcTemplate jdbc) {
        this.execution = execution;
        this.jdbc = jdbc;
    }

    private record Due(Long ledger, Long id, LocalDate date) {}

    @Scheduled(initialDelay = 5_000, fixedDelay = 60_000)
    void generateDue() {
        var today = LocalDate.now(PlanningController.ZONE);
        var due = jdbc.query("""
                select ledger_id,id,next_date from recurring_rules
                where active=true and mode='AUTO' and next_date<=?
                order by next_date,id
                """, (rs, index) -> new Due(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class)), today);
        for (var item : due) {
            try {
                execution.run(item.ledger(), item.id(), item.date(), RecurringController.Mode.AUTO, null);
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(RecurringSchedule.class).warn("반복 거래 {} 실행 보류", item.id(), failure);
            }
        }
    }
}
