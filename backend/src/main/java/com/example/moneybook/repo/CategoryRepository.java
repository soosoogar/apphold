package com.example.moneybook.repo; import com.example.moneybook.domain.Category; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*;
public interface CategoryRepository extends JpaRepository<Category,Long>{ List<Category> findByLedgerIdAndActiveTrueOrderByTypeAscNameAsc(Long id); Optional<Category> findByIdAndLedgerId(Long id,Long ledgerId); }
