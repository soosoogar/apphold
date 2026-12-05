package com.example.moneybook.ledger;
import com.example.moneybook.domain.PaymentMethod; import com.example.moneybook.repo.PaymentMethodRepository; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.core.Authentication; import org.springframework.web.bind.annotation.*; import java.util.*;
@RestController @RequestMapping("/api/v1") public class PaymentMethodController {
 private final PaymentMethodRepository repo; private final LedgerAccess access; public PaymentMethodController(PaymentMethodRepository r,LedgerAccess a){repo=r;access=a;}
 public record Request(@NotNull PaymentMethod.Type type,@NotBlank @Size(max=60) String name,long balance){}
 @GetMapping("/ledgers/{id}/payment-methods") List<PaymentMethod> list(@PathVariable Long id,Authentication a){access.require(id,a);return repo.findByLedgerIdAndActiveTrueOrderByName(id);}
 @PostMapping("/ledgers/{id}/payment-methods") PaymentMethod add(@PathVariable Long id,@Valid @RequestBody Request r,Authentication a){access.require(id,a);return repo.save(new PaymentMethod(id,r.type(),r.name(),r.balance()));}
 @DeleteMapping("/payment-methods/{id}") void disable(@PathVariable Long id,Authentication a){var p=repo.findById(id).orElseThrow();access.require(p.ledgerId,a);p.active=false;repo.save(p);}
}
