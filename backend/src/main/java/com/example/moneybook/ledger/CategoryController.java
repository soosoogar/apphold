package com.example.moneybook.ledger;
import com.example.moneybook.domain.Category; import com.example.moneybook.repo.CategoryRepository; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.core.Authentication; import org.springframework.web.bind.annotation.*; import java.util.*;
import org.springframework.transaction.annotation.Transactional;
@RestController @RequestMapping("/api/v1") public class CategoryController {
 private final CategoryRepository repo; private final LedgerAccess access; public CategoryController(CategoryRepository r,LedgerAccess a){repo=r;access=a;}
 public record Request(@NotNull Category.Type type,@NotBlank @Size(max=50) String name,
                       @Size(max=50) String icon,@Size(max=20) String color){}
 public record Edit(@NotBlank @Size(max=50) String name) {}
 @GetMapping("/ledgers/{id}/categories") List<Category> list(@PathVariable Long id,Authentication a){access.require(id,a);return repo.findByLedgerIdAndActiveTrueOrderByTypeAscNameAsc(id);}
 @PostMapping("/ledgers/{id}/categories")
 @Transactional
 Category add(@PathVariable Long id,@Valid @RequestBody Request r,Authentication a){access.lock(id,a);return repo.save(new Category(id,r.type(),r.name(),r.icon(),r.color(),false));}
 @PatchMapping("/categories/{id}")
 @Transactional
 public Category edit(@PathVariable Long id, @Valid @RequestBody Edit request, Authentication auth) {
  var category = lock(id, auth);
  category.name = request.name().trim();
  return category;
 }

 @DeleteMapping("/categories/{id}")
 @Transactional
 public void disable(@PathVariable Long id, Authentication auth) {
  var category = lock(id, auth);
  category.active = false;
 }

 private Category lock(Long id, Authentication auth) {
  access.lock(repo.findLedgerId(id).orElseThrow(), auth);
  return repo.findById(id).orElseThrow();
 }
}
