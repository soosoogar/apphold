package com.example.moneybook.ledger;

import com.example.moneybook.domain.Category;
import com.example.moneybook.repo.CategoryRepository;
import org.springframework.stereotype.Component;
import java.util.List;

@Component
public class DefaultCategories {
    private final CategoryRepository categories;

    public DefaultCategories(CategoryRepository categories) { this.categories = categories; }

    public void seed(Long ledger) {
        categories.saveAll(List.of(
            new Category(ledger, Category.Type.EXPENSE, "식비", "restaurant", "#FF7043", true),
            new Category(ledger, Category.Type.EXPENSE, "교통", "directions_bus", "#42A5F5", true),
            new Category(ledger, Category.Type.EXPENSE, "생활", "home", "#66BB6A", true),
            new Category(ledger, Category.Type.INCOME, "급여", "payments", "#26A69A", true),
            new Category(ledger, Category.Type.INCOME, "기타 수입", "savings", "#7E57C2", true)
        ));
    }
}
