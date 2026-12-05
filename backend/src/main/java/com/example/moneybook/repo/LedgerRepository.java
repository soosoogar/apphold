package com.example.moneybook.repo; import com.example.moneybook.domain.Ledger; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*;
public interface LedgerRepository extends JpaRepository<Ledger,Long>{
 Optional<Ledger> findByIdAndOwnerId(Long id,Long ownerId);
 List<Ledger> findByOwnerId(Long ownerId);
 @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @org.springframework.data.jpa.repository.Query("select l from Ledger l where l.id = :id")
 Optional<Ledger> lock(@org.springframework.data.repository.query.Param("id") Long id);
}
