package com.example.moneybook.ledger;
import com.example.moneybook.domain.Category; import com.example.moneybook.repo.CategoryRepository; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.core.Authentication; import org.springframework.web.bind.annotation.*; import java.util.*;
@RestController @RequestMapping("/api/v1") public class CategoryController {
 private final CategoryRepository repo; private final LedgerAccess access; public CategoryController(CategoryRepository r,LedgerAccess a){repo=r;access=a;}
 public record Request(@NotNull Category.Type type,@NotBlank @Size(max=50) String name,String icon,String color){}
 @GetMapping("/ledgers/{id}/categories") List<Category> list(@PathVariable Long id,Authentication a){access.require(id,a);return repo.findByLedgerIdAndActiveTrueOrderByTypeAscNameAsc(id);}
 @PostMapping("/ledgers/{id}/categories") Category add(@PathVariable Long id,@Valid @RequestBody Request r,Authentication a){access.require(id,a);return repo.save(new Category(id,r.type(),r.name(),r.icon(),r.color(),false));}
 @DeleteMapping("/categories/{id}") void disable(@PathVariable Long id,Authentication a){var c=repo.findById(id).orElseThrow();access.require(c.ledgerId,a);c.active=false;repo.save(c);}
}
