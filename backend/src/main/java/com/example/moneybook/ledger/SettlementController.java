package com.example.moneybook.ledger;

import com.example.moneybook.domain.MoneyTransaction;
import com.example.moneybook.repo.LedgerRepository;
import com.example.moneybook.repo.TransactionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}/settlements")
public class SettlementController {
    public enum Mode { EQUAL, FIXED, RATIO }
    public enum Step { SENT, RECEIVED }
    public record Part(@NotNull @Positive Long memberId, @PositiveOrZero long value) {}
    public record Create(@NotNull @Positive Long transactionId, @NotNull @Positive Long payerId, @NotNull Mode mode,
                         @NotNull @Size(min = 2, max = 100) List<@NotNull @Valid Part> parts) {}
    public record Status(@NotNull Step step) {}
    public record Share(long memberId, String memberName, long amount, OffsetDateTime sentAt, OffsetDateTime receivedAt) {}
    public record Plan(long id, long transactionId, long payerId, String payerName, String title,
                       long amount, Mode mode, OffsetDateTime createdAt, List<Share> shares) {}
    private record Fraction(long memberId, long base, BigInteger remainder) {}

    private final LedgerAccess access;
    private final TransactionRepository transactions;
    private final JdbcTemplate jdbc;

    public SettlementController(LedgerAccess access, TransactionRepository transactions, JdbcTemplate jdbc) {
        this.access = access;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<Plan> list(@PathVariable long ledger, Authentication auth) {
        requireShared(ledger, auth);
        return plans(ledger, null);
    }

    @PostMapping
    @Transactional
    public Plan create(@PathVariable long ledger, @Valid @RequestBody Create request, Authentication auth) {
        access.lock(ledger, auth);
        var shared = requireShared(ledger, auth);
        var expense = transactions.findById(request.transactionId())
            .filter(tx -> tx.ledgerId == ledger && tx.deletedAt == null && tx.type == MoneyTransaction.Type.EXPENSE)
            .orElseThrow(SettlementController::missing);
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from expense_settlements where transaction_id=?)",
                Boolean.class, expense.id))) throw conflict("이미 정산이 만들어진 지출입니다.");

        var eligible = new HashMap<Long, String>();
        jdbc.query("""
            select m.id,m.nickname from members m
            where m.id=? or exists(select 1 from ledger_members lm
                where lm.member_id=m.id and lm.ledger_id=? and lm.role='EDITOR')
            """, row -> { eligible.put(row.getLong(1), row.getString(2)); }, shared.ownerId, ledger);
        var ids = new HashSet<Long>();
        for (var part : request.parts()) {
            if (!ids.add(part.memberId()) || !eligible.containsKey(part.memberId())) {
                throw new IllegalArgumentException("편집 권한이 있는 서로 다른 멤버를 선택하세요.");
            }
        }
        if (!ids.contains(request.payerId())) throw new IllegalArgumentException("결제자를 참여자에 포함하세요.");
        var amounts = divide(expense.amount, request.mode(), request.parts());
        Long id = jdbc.queryForObject("""
            insert into expense_settlements(ledger_id,transaction_id,payer_id,payer_name,title,amount,mode)
            values(?,?,?,?,?,?,?) returning id
            """, Long.class, ledger, expense.id, request.payerId(), eligible.get(request.payerId()),
            expense.merchant == null || expense.merchant.isBlank() ? "공유 지출" : expense.merchant,
            expense.amount, request.mode().name());
        amounts.forEach((member, amount) -> jdbc.update("""
            insert into expense_shares(settlement_id,member_id,member_name,amount) values(?,?,?,?)
            """, id, member, eligible.get(member), amount));
        return plans(ledger, id).getFirst();
    }

    @PutMapping("/{id}/shares/{member}/status")
    @Transactional
    public void status(@PathVariable long ledger, @PathVariable long id, @PathVariable long member,
                       @Valid @RequestBody Status request, Authentication auth) {
        access.lock(ledger, auth);
        var plan = plans(ledger, id).stream().findFirst().orElseThrow(SettlementController::missing);
        var share = plan.shares().stream().filter(row -> row.memberId() == member && row.amount() > 0 &&
            row.memberId() != plan.payerId()).findFirst().orElseThrow(SettlementController::missing);
        long actor = (Long) auth.getPrincipal();
        if (request.step() == Step.SENT) {
            if (actor != member) throw forbidden();
            if (share.sentAt() == null) jdbc.update(
                "update expense_shares set sent_at=clock_timestamp() where settlement_id=? and member_id=?", id, member);
        } else {
            if (actor != plan.payerId()) throw forbidden();
            if (share.sentAt() == null) throw conflict("보낼 사람이 송금 완료를 먼저 표시해야 합니다.");
            if (share.receivedAt() == null) jdbc.update(
                "update expense_shares set received_at=clock_timestamp() where settlement_id=? and member_id=?", id, member);
        }
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void cancel(@PathVariable long ledger, @PathVariable long id, Authentication auth) {
        access.lock(ledger, auth);
        var plan = plans(ledger, id).stream().findFirst().orElseThrow(SettlementController::missing);
        if (plan.shares().stream().anyMatch(s -> s.sentAt() != null)) {
            throw conflict("송금이 시작된 정산은 취소할 수 없습니다.");
        }
        jdbc.update("delete from expense_settlements where id=? and ledger_id=?", id, ledger);
    }

    private com.example.moneybook.domain.Ledger requireShared(long id, Authentication auth) {
        var ledger = access.require(id, auth);
        if (!ledger.shared) throw missing();
        return ledger;
    }

    private List<Plan> plans(long ledger, Long id) {
        var sql = """
            select p.*,s.member_id,s.member_name,s.amount as share_amount,s.sent_at,s.received_at
            from expense_settlements p join expense_shares s on s.settlement_id=p.id
            where p.ledger_id=?
            """ + (id == null ? "" : " and p.id=?") + " order by p.id desc,s.member_id";
        return jdbc.query(sql, rows -> {
            var result = new LinkedHashMap<Long, Plan>();
            while (rows.next()) {
                var key = rows.getLong("id");
                var plan = result.get(key);
                if (plan == null) {
                    plan = new Plan(key, rows.getLong("transaction_id"), rows.getLong("payer_id"),
                        rows.getString("payer_name"), rows.getString("title"), rows.getLong("amount"),
                        Mode.valueOf(rows.getString("mode")), rows.getObject("created_at", OffsetDateTime.class), new ArrayList<>());
                    result.put(key, plan);
                }
                plan.shares().add(new Share(rows.getLong("member_id"), rows.getString("member_name"),
                    rows.getLong("share_amount"), rows.getObject("sent_at", OffsetDateTime.class),
                    rows.getObject("received_at", OffsetDateTime.class)));
            }
            return List.copyOf(result.values());
        }, id == null ? new Object[]{ledger} : new Object[]{ledger, id});
    }

    static Map<Long, Long> divide(long amount, Mode mode, List<Part> parts) {
        var total = BigInteger.valueOf(amount);
        var values = parts.stream().map(part -> BigInteger.valueOf(mode == Mode.EQUAL ? 1 : part.value())).toList();
        var sum = values.stream().reduce(BigInteger.ZERO, BigInteger::add);
        var result = new LinkedHashMap<Long, Long>();
        if (mode == Mode.FIXED) {
            if (!sum.equals(total)) throw new IllegalArgumentException("분담액 합계가 지출 금액과 같아야 합니다.");
            parts.forEach(part -> result.put(part.memberId(), part.value()));
            return result;
        }
        if (values.stream().anyMatch(value -> value.signum() <= 0)) {
            throw new IllegalArgumentException("비율은 1 이상이어야 합니다.");
        }
        var fractions = new ArrayList<Fraction>();
        long remaining = amount;
        for (int i = 0; i < parts.size(); i++) {
            var quotient = total.multiply(values.get(i)).divideAndRemainder(sum);
            var base = quotient[0].longValueExact();
            remaining -= base;
            fractions.add(new Fraction(parts.get(i).memberId(), base, quotient[1]));
        }
        fractions.sort(Comparator.comparing(Fraction::remainder).reversed().thenComparingLong(Fraction::memberId));
        for (int i = 0; i < fractions.size(); i++) {
            var share = fractions.get(i);
            result.put(share.memberId(), share.base() + (i < remaining ? 1 : 0));
        }
        return result;
    }

    private static NoSuchElementException missing() { return new NoSuchElementException("정산할 공유 지출을 찾을 수 없습니다."); }
    private static ResponseStatusException conflict(String text) { return new ResponseStatusException(HttpStatus.CONFLICT, text); }
    private static ResponseStatusException forbidden() { return new ResponseStatusException(HttpStatus.FORBIDDEN, "송금 당사자만 표시할 수 있습니다."); }
}

@org.springframework.stereotype.Component
class SettlementGuards {
    private final LedgerRepository ledgers;
    private final JdbcTemplate jdbc;

    SettlementGuards(LedgerRepository ledgers, JdbcTemplate jdbc) {
        this.ledgers = ledgers;
        this.jdbc = jdbc;
    }

    void requireUnsettledTransaction(MoneyTransaction tx) {
        if (tx.type != MoneyTransaction.Type.EXPENSE || !ledgers.findById(tx.ledgerId).orElseThrow().shared) return;
        if (hasPlan(tx.id)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "정산이 있는 거래의 금액·유형 변경과 삭제는 지원하지 않습니다.");
        }
    }

    boolean hasPlan(long transaction) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "select exists(select 1 from expense_settlements where transaction_id=?)", Boolean.class, transaction));
    }

    void requireNoOutstandingShare(long ledger, long member) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from expense_settlements p join expense_shares s on s.settlement_id=p.id
                where p.ledger_id=? and (p.payer_id=? or s.member_id=?) and s.member_id<>p.payer_id
                  and s.amount>0 and s.received_at is null)
            """, Boolean.class, ledger, member, member))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "진행 중인 정산을 완료하거나 취소한 뒤 권한을 변경하세요.");
        }
    }
}
