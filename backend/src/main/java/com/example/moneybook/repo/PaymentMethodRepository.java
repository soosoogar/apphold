package com.example.moneybook.repo; import com.example.moneybook.domain.PaymentMethod; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*;
public interface PaymentMethodRepository extends JpaRepository<PaymentMethod,Long>{ List<PaymentMethod> findByLedgerIdAndActiveTrueOrderByName(Long id); Optional<PaymentMethod> findByIdAndLedgerId(Long id,Long ledgerId); }
