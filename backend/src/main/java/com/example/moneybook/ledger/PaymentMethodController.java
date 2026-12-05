package com.example.moneybook.ledger;
import com.example.moneybook.domain.PaymentMethod; import com.example.moneybook.repo.PaymentMethodRepository; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.core.Authentication; import org.springframework.web.bind.annotation.*; import java.util.*;
import org.springframework.transaction.annotation.Transactional;
@RestController @RequestMapping("/api/v1") public class PaymentMethodController {
 private final PaymentMethodRepository repo; private final LedgerAccess access; public PaymentMethodController(PaymentMethodRepository r,LedgerAccess a){repo=r;access=a;}
 public record Request(@NotNull PaymentMethod.Type type, @NotBlank @Size(max=60) String name,
                       long balance, Long linkedAccountId) {}
 public record Edit(@NotBlank @Size(max=60) String name, Long linkedAccountId) {}
 @GetMapping("/ledgers/{id}/payment-methods") List<PaymentMethod> list(@PathVariable Long id,Authentication a){access.require(id,a);return repo.findByLedgerIdAndActiveTrueOrderByName(id);}
 @PostMapping("/ledgers/{id}/payment-methods")
 @Transactional
 public PaymentMethod add(@PathVariable Long id, @Valid @RequestBody Request request, Authentication auth) {
  access.lock(id, auth);
  if (request.type() == PaymentMethod.Type.DEBIT_CARD && request.balance() != 0) {
   throw new IllegalArgumentException("체크카드는 연결 계좌의 잔액을 사용합니다.");
  }
  var payment = new PaymentMethod(id, request.type(), request.name().trim(), request.balance());
  setAccount(payment, request.linkedAccountId());
  return repo.save(payment);
 }

 @PatchMapping("/payment-methods/{id}")
 @Transactional
 public PaymentMethod edit(@PathVariable Long id, @Valid @RequestBody Edit request, Authentication auth) {
  var payment = lock(id, auth);
  setAccount(payment, request.linkedAccountId());
  payment.name = request.name().trim();
  return payment;
 }

 @DeleteMapping("/payment-methods/{id}")
 @Transactional
 public void disable(@PathVariable Long id, Authentication auth) {
  var payment = lock(id, auth);
  if (repo.existsByLedgerIdAndLinkedAccountIdAndActiveTrue(payment.ledgerId, id)) {
   throw new IllegalArgumentException("이 계좌에 연결된 체크카드를 먼저 변경하거나 숨겨 주세요.");
  }
  payment.active = false;
 }

 private PaymentMethod lock(Long id, Authentication auth) {
  Long ledger = repo.findLedgerId(id).orElseThrow();
  access.lock(ledger, auth);
  return repo.lock(id, ledger).orElseThrow();
 }

 private void setAccount(PaymentMethod payment, Long accountId) {
  if (payment.type != PaymentMethod.Type.DEBIT_CARD) {
   if (accountId != null) throw new IllegalArgumentException("체크카드만 계좌를 연결할 수 있습니다.");
   return;
  }
  if (accountId == null) throw new IllegalArgumentException("연결 계좌를 선택하세요.");
  var account = repo.lock(accountId, payment.ledgerId)
      .filter(p -> p.active && p.type == PaymentMethod.Type.ACCOUNT)
      .orElseThrow(() -> new IllegalArgumentException("같은 가계부의 활성 계좌를 선택하세요."));
  payment.linkedAccountId = account.id;
 }
}
