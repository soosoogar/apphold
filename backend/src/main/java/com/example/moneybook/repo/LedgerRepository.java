package com.example.moneybook.repo; import com.example.moneybook.domain.Ledger; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*;
public interface LedgerRepository extends JpaRepository<Ledger,Long>{ Optional<Ledger> findByIdAndOwnerId(Long id,Long ownerId); List<Ledger> findByOwnerId(Long ownerId); }
