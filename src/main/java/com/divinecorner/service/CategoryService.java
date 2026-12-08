package com.divinecorner.service;

import com.divinecorner.dto.*;
import com.divinecorner.dto.CreateCategoryRequest;
import com.divinecorner.dto.UpdateCategoryRequest;
import com.divinecorner.dto.response.CategoryResponse;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.entity.Category;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.exception.NotFoundException;
import com.divinecorner.repository.CategoryRepository;
import com.divinecorner.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;

    @Transactional
    // @CacheEvict(value = "categories", allEntries = true) // Temporarily disabled
    public CategoryResponse createCategory(CreateCategoryRequest request) {
        log.info("Creating category: {}", request.getName());

        if (categoryRepository.existsByName(request.getName())) {
            throw new BadRequestException("Category with this name already exists");
        }

        Category category = Category.builder()
                .name(request.getName())
                .description(request.getDescription())
                .imageUrl(request.getImageUrl())
                .icon(request.getIcon())
                .skuPrefix(request.getSkuPrefix())
                .parent(request.getParentId() != null ? findCategoryById(request.getParentId()) : null)
                .sortOrder(request.getSortOrder())
                .active(true)
                .build();

        category = categoryRepository.save(category);
        log.info("Category created with ID: {}", category.getId());

        return mapToResponse(category);
    }

    @Transactional(readOnly = true)
    // @Cacheable(value = "categories", key = "'all-active'") // Temporarily disabled due to Redis serialization issue
    public List<CategoryResponse> getAllActiveCategories() {
        log.info("Fetching all active categories from DB");

        List<Category> all = categoryRepository.findByActiveTrue();
        // products per category, then add every category's count to all its parents (sub tree totals)
        Map<UUID, Long> own = new HashMap<>();
        for (Object[] row : productRepository.countActiveByCategory()) {
            if (row[0] != null) own.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        Map<UUID, Long> total = new HashMap<>();
        for (Category c : all) {
            long n = own.getOrDefault(c.getId(), 0L);
            if (n == 0) continue;
            Set<UUID> seen = new HashSet<>();
            for (Category at = c; at != null && seen.add(at.getId()); at = at.getParent()) {
                total.merge(at.getId(), n, Long::sum);
            }
        }
        return all.stream()
                .sorted(MENU_ORDER)
                .map(c -> {
                    CategoryResponse r = mapToResponse(c);
                    r.setProductCount(total.getOrDefault(c.getId(), 0L));
                    return r;
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<CategoryResponse> getAllCategories(Pageable pageable) {
        Page<Category> page = categoryRepository.findAll(pageable);
        return mapToPageResponse(page);
    }

    @Transactional(readOnly = true)
    // @Cacheable(value = "categories", key = "#id") // Temporarily disabled
    public CategoryResponse getCategoryById(UUID id) {
        log.info("Fetching category by ID: {}", id);

        Category category = findCategoryById(id);
        return mapToResponse(category);
    }

    @Transactional
    // @CacheEvict(value = "categories", allEntries = true) // Temporarily disabled
    public CategoryResponse updateCategory(UUID id, UpdateCategoryRequest request) {
        log.info("Updating category: {}", id);

        Category category = findCategoryById(id);

        if (request.getName() != null && !request.getName().equals(category.getName())) {
            if (categoryRepository.existsByName(request.getName())) {
                throw new BadRequestException("Category with this name already exists");
            }
            category.setName(request.getName());
        }

        if (request.getDescription() != null) category.setDescription(request.getDescription());
        if (request.getImageUrl() != null) category.setImageUrl(request.getImageUrl());
        if (request.getIcon() != null) category.setIcon(request.getIcon());
        if (request.getSkuPrefix() != null) category.setSkuPrefix(request.getSkuPrefix());
        if (request.getActive() != null) category.setActive(request.getActive());
        if (request.getSortOrder() != null) category.setSortOrder(request.getSortOrder());
        if (request.getParentId() != null) {
            String raw = request.getParentId().trim();
            if (raw.isEmpty()) {
                category.setParent(null);
            } else {
                UUID parentId;
                try {
                    parentId = UUID.fromString(raw);
                } catch (IllegalArgumentException e) {
                    throw new BadRequestException("Invalid parent category");
                }
                Category parent = findCategoryById(parentId);
                // A category can't sit under itself or under one of its own sub categories
                for (Category c = parent; c != null; c = c.getParent()) {
                    if (c.getId().equals(category.getId())) {
                        throw new BadRequestException("A category can't be placed under itself or its own sub category");
                    }
                }
                category.setParent(parent);
            }
        }

        category = categoryRepository.save(category);
        log.info("Category updated: {}", id);

        return mapToResponse(category);
    }

    @Transactional
    // @CacheEvict(value = "categories", allEntries = true) // Temporarily disabled
    public void deleteCategory(UUID id) {
        log.info("Deleting category: {}", id);

        Category category = findCategoryById(id);
        if (categoryRepository.existsByParentId(id)) {
            throw new BadRequestException("Category has sub categories. Move or delete them first");
        }
        if (productRepository.existsByCategoryId(id)) {
            throw new BadRequestException("Category has products. Move or delete them first, or mark the category inactive");
        }
        categoryRepository.delete(category);

        log.info("Category deleted: {}", id);
    }

    public Category findCategoryById(UUID id) {
        return categoryRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Category not found"));
    }

    /** The category itself plus every sub category below it (any depth). */
    @Transactional(readOnly = true)
    public List<UUID> descendantIds(UUID rootId) {
        Map<UUID, List<UUID>> children = new HashMap<>();
        for (Category c : categoryRepository.findAll()) {
            if (c.getParent() != null) {
                children.computeIfAbsent(c.getParent().getId(), k -> new ArrayList<>()).add(c.getId());
            }
        }
        List<UUID> out = new ArrayList<>();
        Deque<UUID> todo = new ArrayDeque<>(List.of(rootId));
        Set<UUID> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            UUID id = todo.poll();
            if (!seen.add(id)) continue;
            out.add(id);
            todo.addAll(children.getOrDefault(id, List.of()));
        }
        return out;
    }

    static final Comparator<Category> MENU_ORDER = Comparator
            .comparing((Category c) -> c.getSortOrder() == null ? Integer.MAX_VALUE : c.getSortOrder())
            .thenComparing(c -> c.getName().toLowerCase());

    private CategoryResponse mapToResponse(Category category) {
        Category parent = category.getParent();
        return CategoryResponse.builder()
                .parentId(parent != null ? parent.getId() : null)
                .parentName(parent != null ? parent.getName() : null)
                .sortOrder(category.getSortOrder())
                .id(category.getId())
                .name(category.getName())
                .description(category.getDescription())
                .imageUrl(category.getImageUrl())
                .icon(category.getIcon())
                .skuPrefix(category.getSkuPrefix())
                .active(category.getActive())
                .build();
    }

    private PageResponse<CategoryResponse> mapToPageResponse(Page<Category> page) {
        return PageResponse.<CategoryResponse>builder()
                .content(page.getContent().stream().map(this::mapToResponse).toList())
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .last(page.isLast())
                .build();
    }
}