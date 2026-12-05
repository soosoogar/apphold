package com.example.moneybook.repo; import com.example.moneybook.domain.Category; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*;
public interface CategoryRepository extends JpaRepository<Category,Long>{
 List<Category> findByLedgerIdAndActiveTrueOrderByTypeAscNameAsc(Long id);
 Optional<Category> findByIdAndLedgerId(Long id,Long ledgerId);
 @org.springframework.data.jpa.repository.Query("select c.ledgerId from Category c where c.id = :id")
 Optional<Long> findLedgerId(@org.springframework.data.repository.query.Param("id") Long id);
}
