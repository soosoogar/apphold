package com.example.moneybook.ledger;
import com.example.moneybook.domain.*; import com.example.moneybook.repo.*; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.core.Authentication; import org.springframework.transaction.annotation.Transactional; import org.springframework.web.bind.annotation.*; import java.time.*; import java.util.*;
@RestController @RequestMapping("/api/v1") public class TransactionController {
 private final TransactionRepository txs;
 private final PaymentMethodRepository payments;
 private final CategoryRepository categories;
 private final LedgerAccess access;
 private final ReceiptRepository receipts;

 public TransactionController(TransactionRepository txs, PaymentMethodRepository payments,
                              CategoryRepository categories, LedgerAccess access, ReceiptRepository receipts) {
  this.txs = txs;
  this.payments = payments;
  this.categories = categories;
  this.access = access;
  this.receipts = receipts;
 }
 public record Request(@NotNull MoneyTransaction.Type type,@Positive long amount,@NotNull OffsetDateTime occurredAt,@NotNull Long categoryId,@NotNull Long paymentMethodId,@Size(max=100) String merchant,@Size(max=500) String memo){}
 public record Summary(long income,long expense,long balance){}
 public record ReceiptDetails(Long id, String merchant, long amount, OffsetDateTime occurredAt) {}
 public record Detail(MoneyTransaction transaction, String paymentName, String categoryName,
                      List<ReceiptDetails> receipts) {}

 @GetMapping("/transactions/{id}")
 @Transactional(readOnly = true)
 public Detail detail(@PathVariable Long id, Authentication auth) {
  var transaction = txs.findById(id).filter(t -> t.deletedAt == null)
      .orElseThrow(() -> new NoSuchElementException("거래를 찾을 수 없습니다."));
  access.require(transaction.ledgerId, auth);
  var paymentName = payments.findByIdAndLedgerId(transaction.paymentMethodId, transaction.ledgerId)
      .map(p -> p.name).orElse(null);
  var categoryName = categories.findByIdAndLedgerId(transaction.categoryId, transaction.ledgerId)
      .map(c -> c.name).orElse(null);
  var linkedReceipts = receipts.findByLedgerIdAndTransactionIdOrderByIdAsc(transaction.ledgerId, id).stream()
      .map(r -> new ReceiptDetails(r.id, r.merchant, r.amount, r.occurredAt)).toList();
  return new Detail(transaction, paymentName, categoryName, linkedReceipts);
 }
 @PostMapping("/ledgers/{ledger}/transactions")
 @Transactional
 public MoneyTransaction add(@PathVariable Long ledger, @Valid @RequestBody Request r, Authentication a) {
  access.lock(ledger,a);
  var category = categories.findByIdAndLedgerId(r.categoryId(),ledger)
      .filter(c -> c.active && c.type.name().equals(r.type().name()))
      .orElseThrow(() -> new IllegalArgumentException("거래 유형에 맞는 카테고리를 선택하세요."));
  var payment = payments.lock(r.paymentMethodId(),ledger)
      .filter(p -> p.active).orElseThrow(() -> new IllegalArgumentException("사용 가능한 결제수단을 선택하세요."));
  apply(payment,r.type(),r.amount());
  return txs.save(new MoneyTransaction(ledger,r.type(),r.amount(),r.occurredAt(),category.id,payment.id,r.merchant(),r.memo()));
 }
 @GetMapping("/ledgers/{ledger}/transactions") List<MoneyTransaction> list(@PathVariable Long ledger,@RequestParam(required=false) YearMonth month,Authentication a){access.require(ledger,a);YearMonth m=month==null?YearMonth.now(ZoneId.of("Asia/Seoul")):month;return range(ledger,m);}
 @GetMapping("/ledgers/{ledger}/summary") Summary summary(@PathVariable Long ledger,@RequestParam YearMonth month,Authentication a){access.require(ledger,a);long i=0,e=0;for(var t:range(ledger,month)){if(t.type==MoneyTransaction.Type.INCOME)i+=t.amount;else e+=t.amount;}return new Summary(i,e,i-e);}
 @DeleteMapping("/transactions/{id}") @Transactional void delete(@PathVariable Long id,Authentication a){var t=txs.findById(id).orElseThrow();access.require(t.ledgerId,a);if(t.deletedAt!=null)return;var p=payments.lock(t.paymentMethodId,t.ledgerId).orElseThrow();apply(p,t.type,-t.amount);payments.save(p);t.deletedAt=OffsetDateTime.now();txs.save(t);}
 private List<MoneyTransaction> range(Long ledger,YearMonth m){ZoneId z=ZoneId.of("Asia/Seoul");return txs.inRange(ledger,m.atDay(1).atStartOfDay(z).toOffsetDateTime(),m.plusMonths(1).atDay(1).atStartOfDay(z).toOffsetDateTime());}
 private void apply(PaymentMethod p,MoneyTransaction.Type t,long a){if(p.type==PaymentMethod.Type.CREDIT_CARD){p.balance+=t==MoneyTransaction.Type.EXPENSE?a:-a;}else{p.balance+=t==MoneyTransaction.Type.INCOME?a:-a;}}
}
