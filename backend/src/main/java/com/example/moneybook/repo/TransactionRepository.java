package com.example.moneybook.repo; import com.example.moneybook.domain.MoneyTransaction; import org.springframework.data.jpa.repository.*; import org.springframework.data.repository.query.Param; import java.time.*; import java.util.*;
public interface TransactionRepository extends JpaRepository<MoneyTransaction,Long>, JpaSpecificationExecutor<MoneyTransaction>{
 Optional<MoneyTransaction> findByLedgerIdAndClientId(Long ledgerId, UUID clientId);
 @Query("select t.ledgerId from MoneyTransaction t where t.id = :id")
 Optional<Long> findLedgerId(@Param("id") Long id);
 @Query("select t from MoneyTransaction t where t.ledgerId=:ledger and t.deletedAt is null and t.occurredAt>=:from and t.occurredAt<:to order by t.occurredAt desc") List<MoneyTransaction> inRange(@Param("ledger") Long ledger,@Param("from") OffsetDateTime from,@Param("to") OffsetDateTime to);
}
