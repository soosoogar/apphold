package com.example.moneybook.ledger;
import com.example.moneybook.domain.Ledger; import com.example.moneybook.repo.LedgerRepository; import org.springframework.security.core.Authentication; import org.springframework.stereotype.Component; import java.util.NoSuchElementException;
@Component public class LedgerAccess { private final LedgerRepository repo; public LedgerAccess(LedgerRepository r){repo=r;} public Ledger require(Long id,Authentication a){return repo.findByIdAndOwnerId(id,(Long)a.getPrincipal()).orElseThrow(()->new NoSuchElementException("가계부를 찾을 수 없습니다."));} }
