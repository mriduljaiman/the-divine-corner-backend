package com.divinecorner.repository;

import com.divinecorner.entity.CategoryDisplay;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CategoryDisplayRepository extends JpaRepository<CategoryDisplay, UUID> {
    Optional<CategoryDisplay> findByCategoryId(UUID categoryId);
    List<CategoryDisplay> findByEnabledTrue();
}
