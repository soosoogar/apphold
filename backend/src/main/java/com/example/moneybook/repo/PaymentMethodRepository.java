package com.example.moneybook.repo; import com.example.moneybook.domain.PaymentMethod; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*;
public interface PaymentMethodRepository extends JpaRepository<PaymentMethod,Long>{
 List<PaymentMethod> findByLedgerIdAndActiveTrueOrderByName(Long id);
 Optional<PaymentMethod> findByIdAndLedgerId(Long id,Long ledgerId);
 boolean existsByLedgerIdAndLinkedAccountIdAndActiveTrue(Long ledger, Long accountId);
 @org.springframework.data.jpa.repository.Query("select p.ledgerId from PaymentMethod p where p.id = :id")
 Optional<Long> findLedgerId(@org.springframework.data.repository.query.Param("id") Long id);
 @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @org.springframework.data.jpa.repository.Query("select p from PaymentMethod p where p.id = :id and p.ledgerId = :ledger")
 Optional<PaymentMethod> lock(@org.springframework.data.repository.query.Param("id") Long id,
                              @org.springframework.data.repository.query.Param("ledger") Long ledger);
}
