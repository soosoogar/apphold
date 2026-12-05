package com.example.moneybook.ledger;
import com.example.moneybook.domain.Ledger; import com.example.moneybook.repo.LedgerRepository; import org.springframework.security.core.Authentication; import org.springframework.stereotype.Component; import java.util.NoSuchElementException;
@Component public class LedgerAccess {
 private final LedgerRepository repo;
 public LedgerAccess(LedgerRepository repo) { this.repo = repo; }
 public Ledger require(Long id, Authentication auth) {
  return repo.findByIdAndOwnerId(id,(Long)auth.getPrincipal())
      .orElseThrow(() -> new NoSuchElementException("가계부를 찾을 수 없습니다."));
 }
 public void lock(Long id, Authentication auth) {
  require(id, auth);
  repo.lock(id).orElseThrow();
 }
}
