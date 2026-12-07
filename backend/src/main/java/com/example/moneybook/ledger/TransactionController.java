package com.example.moneybook.ledger;
import com.example.moneybook.domain.*; import com.example.moneybook.repo.*; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.core.Authentication; import org.springframework.transaction.annotation.Transactional; import org.springframework.web.bind.annotation.*; import java.time.*; import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
@RestController @RequestMapping("/api/v1") public class TransactionController {
 private final TransactionRepository txs;
 private final PaymentMethodRepository payments;
 private final CategoryRepository categories;
 private final LedgerAccess access;
 private final ReceiptRepository receipts;
 private final JdbcTemplate jdbc;
 private final TransactionAudit audit;
 private final SettlementGuards settlements;

 public TransactionController(TransactionRepository txs, PaymentMethodRepository payments,
                              CategoryRepository categories, LedgerAccess access, ReceiptRepository receipts,
                              JdbcTemplate jdbc, TransactionAudit audit, SettlementGuards settlements) {
  this.txs = txs;
  this.payments = payments;
  this.categories = categories;
  this.access = access;
  this.receipts = receipts;
  this.jdbc = jdbc;
  this.audit = audit;
  this.settlements = settlements;
 }
 public record Request(@NotNull MoneyTransaction.Type type,@Positive long amount,@NotNull OffsetDateTime occurredAt,@NotNull Long categoryId,@NotNull Long paymentMethodId,@Size(max=100) String merchant,@Size(max=500) String memo){}
 public record Summary(long income,long expense,long balance){}
 public record Edit(@NotNull @Valid Request transaction, @NotNull @PositiveOrZero Long version) {}
 public record TransferRequest(@Positive long amount, @PositiveOrZero long feeAmount,
                               @NotNull OffsetDateTime occurredAt, @NotNull Long fromPaymentMethodId,
                               @NotNull Long toPaymentMethodId, @Size(max=500) String memo) {}
 public record TransferEdit(@NotNull @Valid TransferRequest transfer, @NotNull @PositiveOrZero Long version) {}
 public record ReceiptDetails(Long id, String merchant, long amount, OffsetDateTime occurredAt, String source) {}
 public record Detail(MoneyTransaction transaction, String paymentName, String destinationPaymentName,
                      String debitAccountName, String categoryName,
                      List<ReceiptDetails> receipts, boolean hasSettlement) {}

 @GetMapping("/transactions/{id}")
 @Transactional(readOnly = true)
 public Detail detail(@PathVariable Long id, Authentication auth) {
  var transaction = txs.findById(id).filter(t -> t.deletedAt == null)
      .orElseThrow(() -> new NoSuchElementException("거래를 찾을 수 없습니다."));
  var ledger = access.require(transaction.ledgerId, auth);
  var paymentName = payments.findByIdAndLedgerId(transaction.paymentMethodId, transaction.ledgerId)
      .map(p -> p.name).orElse(null);
  var categoryName = transaction.categoryId == null ? null :
      categories.findByIdAndLedgerId(transaction.categoryId, transaction.ledgerId).map(c -> c.name).orElse(null);
  var destination = transaction.destinationPaymentMethodId == null ? null :
      payments.findByIdAndLedgerId(transaction.destinationPaymentMethodId, transaction.ledgerId).map(p -> p.name).orElse(null);
  var linkedReceipts = receipts.findByLedgerIdAndTransactionIdOrderByIdAsc(transaction.ledgerId, id).stream()
      .map(r -> new ReceiptDetails(r.id, r.merchant, r.amount, r.occurredAt, r.source)).toList();
  var debitAccount = transaction.debitAccountId == null ? null :
      payments.findByIdAndLedgerId(transaction.debitAccountId, transaction.ledgerId).map(p -> p.name).orElse(null);
  return new Detail(transaction, paymentName, destination, debitAccount, categoryName, linkedReceipts,
      ledger.shared && settlements.hasPlan(id));
 }
 @PostMapping("/ledgers/{ledger}/transactions")
 @Transactional
 public MoneyTransaction add(@PathVariable Long ledger, @Valid @RequestBody Request r,
                             @RequestHeader(value = "Idempotency-Key", required = false) UUID clientId, Authentication a) {
  access.lock(ledger,a);
  if (clientId != null) {
   var previous = txs.findByLedgerIdAndClientId(ledger, clientId);
   if (previous.isPresent()) return previous.get();
  }
  var transaction = addToLockedLedger(ledger, r, clientId);
  audit.created(transaction, a);
  return transaction;
 }

 MoneyTransaction addToLockedLedger(Long ledger, Request r) {
  return addToLockedLedger(ledger, r, null);
 }

 private MoneyTransaction addToLockedLedger(Long ledger, Request r, UUID clientId) {
  var transaction = new MoneyTransaction(ledger,r.type(),r.amount(),r.occurredAt(),r.categoryId(),r.paymentMethodId(),r.merchant(),r.memo());
  transaction.clientId = clientId;
  updateStandard(transaction, r);
  return txs.save(transaction);
 }

 @PatchMapping("/transactions/{id}")
 @Transactional
 public MoneyTransaction edit(@PathVariable Long id, @Valid @RequestBody Edit request,
                              @RequestHeader(value = "Idempotency-Key", required = false) UUID clientId,
                              Authentication auth) {
  var transaction = lockTransaction(id, auth);
  if (mutationApplied(id, clientId, "EDIT")) return transaction;
  checkVersion(transaction, request.version());
  if (transaction.type == MoneyTransaction.Type.TRANSFER) {
   throw new IllegalArgumentException("이체 수정 화면을 사용하세요.");
  }
  if (transaction.type != request.transaction().type() || transaction.amount != request.transaction().amount()) {
   settlements.requireUnsettledTransaction(transaction);
  }
  var before = audit.capture(transaction);
  applyTransaction(transaction, true);
  updateStandard(transaction, request.transaction());
  recordMutation(id, clientId, "EDIT");
  audit.updated(transaction, auth, before);
  return txs.saveAndFlush(transaction);
 }

 @PostMapping("/ledgers/{ledger}/transfers")
 @Transactional
 public MoneyTransaction transfer(@PathVariable Long ledger, @Valid @RequestBody TransferRequest request,
                                  @RequestHeader(value = "Idempotency-Key", required = false) UUID clientId,
                                  Authentication auth) {
  access.lock(ledger, auth);
  if (clientId != null) {
   var previous = txs.findByLedgerIdAndClientId(ledger, clientId);
   if (previous.isPresent()) return previous.get();
  }
  var transaction = new MoneyTransaction(ledger, MoneyTransaction.Type.TRANSFER, request.amount(),
      request.occurredAt(), null, request.fromPaymentMethodId(), null, request.memo());
  transaction.clientId = clientId;
  updateTransfer(transaction, request);
  txs.save(transaction);
  audit.created(transaction, auth);
  return transaction;
 }

 @PatchMapping("/transfers/{id}")
 @Transactional
 public MoneyTransaction editTransfer(@PathVariable Long id, @Valid @RequestBody TransferEdit request,
                                      @RequestHeader(value = "Idempotency-Key", required = false) UUID clientId,
                                      Authentication auth) {
  var transaction = lockTransaction(id, auth);
  if (mutationApplied(id, clientId, "TRANSFER")) return transaction;
  checkVersion(transaction, request.version());
  if (transaction.type != MoneyTransaction.Type.TRANSFER) {
   throw new IllegalArgumentException("이체 거래를 선택하세요.");
  }
  var before = audit.capture(transaction);
  applyTransaction(transaction, true);
  updateTransfer(transaction, request.transfer());
  recordMutation(id, clientId, "TRANSFER");
  audit.updated(transaction, auth, before);
  return txs.saveAndFlush(transaction);
 }

 private void updateStandard(MoneyTransaction transaction, Request request) {
  var previous = transaction.id != null;
  if (request.type() == MoneyTransaction.Type.TRANSFER) {
   throw new IllegalArgumentException("이체 등록 화면을 사용하세요.");
  }
  categories.findByIdAndLedgerId(request.categoryId(), transaction.ledgerId)
      .filter(c -> c.type.name().equals(request.type().name()) &&
          (c.active || (previous && c.id.equals(transaction.categoryId))))
      .orElseThrow(() -> new IllegalArgumentException("거래 유형에 맞는 카테고리를 선택하세요."));
  boolean samePayment = previous && request.paymentMethodId().equals(transaction.paymentMethodId);
  var payment = requirePayment(transaction.ledgerId, request.paymentMethodId(), samePayment);
  if (!samePayment) {
   transaction.debitAccountId = null;
   if (payment.type == PaymentMethod.Type.DEBIT_CARD) {
    if (payment.linkedAccountId == null) throw new IllegalArgumentException("체크카드의 연결 계좌를 먼저 설정하세요.");
    transaction.debitAccountId = requirePayment(transaction.ledgerId, payment.linkedAccountId, false).id;
   }
  }
  transaction.type = request.type();
  transaction.amount = request.amount();
  transaction.occurredAt = request.occurredAt();
  transaction.categoryId = request.categoryId();
  transaction.paymentMethodId = request.paymentMethodId();
  transaction.merchant = request.merchant();
  transaction.memo = request.memo();
  applyTransaction(transaction, false);
 }

 private void updateTransfer(MoneyTransaction transaction, TransferRequest request) {
  if (request.fromPaymentMethodId().equals(request.toPaymentMethodId())) {
   throw new IllegalArgumentException("출금 수단과 입금 수단은 달라야 합니다.");
  }
  var previous = transaction.id != null;
  var from = requirePayment(transaction.ledgerId, request.fromPaymentMethodId(),
      previous && request.fromPaymentMethodId().equals(transaction.paymentMethodId));
  var to = requirePayment(transaction.ledgerId, request.toPaymentMethodId(),
      previous && request.toPaymentMethodId().equals(transaction.destinationPaymentMethodId));
  if ((from.type != PaymentMethod.Type.CASH && from.type != PaymentMethod.Type.ACCOUNT)
      || to.type == PaymentMethod.Type.DEBIT_CARD) {
   throw new IllegalArgumentException("이체는 현금·계좌에서 현금·계좌·신용카드로만 가능합니다.");
  }
  transaction.amount = request.amount();
  transaction.occurredAt = request.occurredAt();
  transaction.paymentMethodId = from.id;
  transaction.destinationPaymentMethodId = to.id;
  transaction.feeAmount = request.feeAmount();
  transaction.memo = request.memo();
  applyTransaction(transaction, false);
 }

 private PaymentMethod requirePayment(Long ledger, Long id, boolean allowHidden) {
  return payments.lock(id, ledger).filter(p -> allowHidden || p.active)
      .orElseThrow(() -> new IllegalArgumentException("사용 가능한 결제수단을 선택하세요."));
 }

 private MoneyTransaction lockTransaction(Long id, Authentication auth) {
  var ledger = txs.findLedgerId(id).orElseThrow(() -> new NoSuchElementException("거래를 찾을 수 없습니다."));
  access.lock(ledger, auth);
  return txs.findById(id).orElseThrow(() -> new NoSuchElementException("거래를 찾을 수 없습니다."));
 }

 private static void checkVersion(MoneyTransaction transaction, Long version) {
  if (transaction.deletedAt != null) throw new NoSuchElementException("거래를 찾을 수 없습니다.");
  if (transaction.version != version) {
   throw new ResponseStatusException(HttpStatus.CONFLICT, "다른 곳에서 변경된 거래입니다. 다시 열어 주세요.");
  }
 }

 private boolean mutationApplied(Long id, UUID clientId, String operation) {
  return clientId != null && Boolean.TRUE.equals(jdbc.queryForObject(
      "select exists (select 1 from transaction_mutations where transaction_id = ? and client_id = ? and operation = ?)",
      Boolean.class, id, clientId, operation));
 }

 private void recordMutation(Long id, UUID clientId, String operation) {
  if (clientId != null) jdbc.update(
      "insert into transaction_mutations (transaction_id, client_id, operation) values (?, ?, ?)",
      id, clientId, operation);
 }

 private void applyTransaction(MoneyTransaction transaction, boolean reverse) {
  var from = requirePayment(transaction.ledgerId, transaction.paymentMethodId, true);
  long amount = reverse ? -transaction.amount : transaction.amount;
  if (transaction.type != MoneyTransaction.Type.TRANSFER) {
   boolean increases = (transaction.type == MoneyTransaction.Type.INCOME) != (from.type == PaymentMethod.Type.CREDIT_CARD);
   changeBalance(from, increases ? amount : -amount);
   if (transaction.debitAccountId != null) {
    changeBalance(requirePayment(transaction.ledgerId, transaction.debitAccountId, true),
        increases ? amount : -amount);
   }
   return;
  }
  var to = requirePayment(transaction.ledgerId, transaction.destinationPaymentMethodId, true);
  long fee = reverse ? -transaction.feeAmount : transaction.feeAmount;
  changeBalance(from, -addMoney(amount, fee));
  changeBalance(to, to.type == PaymentMethod.Type.CREDIT_CARD ? -amount : amount);
 }

 private static void changeBalance(PaymentMethod payment, long amount) {
  payment.balance = addMoney(payment.balance, amount);
 }

 private static long addMoney(long first, long second) {
  try {
   return Math.addExact(first, second);
  } catch (ArithmeticException e) {
   throw new IllegalArgumentException("처리할 수 있는 금액 범위를 초과했습니다.");
  }
 }
 @GetMapping("/ledgers/{ledger}/transactions") List<MoneyTransaction> list(@PathVariable Long ledger,@RequestParam(required=false) YearMonth month,Authentication a){access.require(ledger,a);YearMonth m=month==null?YearMonth.now(ZoneId.of("Asia/Seoul")):month;return range(ledger,m);}
 @GetMapping("/ledgers/{ledger}/summary")
 public Summary summary(@PathVariable Long ledger, @RequestParam YearMonth month, Authentication auth) {
  access.require(ledger, auth);
  long income = 0, expense = 0;
  for (var transaction : range(ledger, month)) {
   switch (transaction.type) {
    case INCOME -> income = addMoney(income, transaction.amount);
    case EXPENSE -> expense = addMoney(expense, transaction.amount);
    case TRANSFER -> expense = addMoney(expense, transaction.feeAmount);
   }
  }
  return new Summary(income, expense, addMoney(income, -expense));
 }

 @DeleteMapping("/transactions/{id}")
 @Transactional
 public void delete(@PathVariable Long id, @RequestParam(required = false) @PositiveOrZero Long version,
                    Authentication auth) {
  var transaction = lockTransaction(id, auth);
  if (transaction.deletedAt != null) return;
  if (version != null) checkVersion(transaction, version);
  settlements.requireUnsettledTransaction(transaction);
  var before = audit.capture(transaction);
  applyTransaction(transaction, true);
  transaction.deletedAt = OffsetDateTime.now();
  audit.deleted(transaction, auth, before);
 }
 private List<MoneyTransaction> range(Long ledger,YearMonth m){ZoneId z=ZoneId.of("Asia/Seoul");return txs.inRange(ledger,m.atDay(1).atStartOfDay(z).toOffsetDateTime(),m.plusMonths(1).atDay(1).atStartOfDay(z).toOffsetDateTime());}
}
