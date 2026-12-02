package com.techora.catalog.application.service;

import com.techora.catalog.application.model.CategoryView;
import com.techora.catalog.controller.request.CategoryRequest;
import com.techora.catalog.domain.entity.CategoryEntity;
import com.techora.catalog.persistence.mapper.CategoryMapper;
import com.techora.catalog.persistence.repository.CategoryRepository;
import com.techora.catalog.projection.event.CategoryProjectionChangedEvent;
import com.techora.common.application.aop.BusinessException;
import com.techora.common.application.constant.ResponseCode;
import com.techora.common.domain.event.InternalEventPublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private CategoryRepository repository;
    @Mock
    private CategoryMapper mapper;
    @Mock
    private InternalEventPublisher internalEventPublisher;

    @InjectMocks
    private CategoryService categoryService;

    @Test
    void create_savesCategoryWithGeneratedSlug() {
        CategoryRequest request = new CategoryRequest("Gaming Laptops", "High perf", true);
        CategoryEntity entity = CategoryEntity.builder().id(UUID.randomUUID()).name("Gaming Laptops").slug("gaming-laptops").build();
        CategoryView expected = mock(CategoryView.class);

        when(repository.existsByNameIgnoreCaseOrSlug("Gaming Laptops", "gaming-laptops")).thenReturn(false);
        when(mapper.toEntity(request, "gaming-laptops")).thenReturn(entity);
        when(repository.save(entity)).thenReturn(entity);
        when(mapper.toView(entity)).thenReturn(expected);

        CategoryView result = categoryService.create(request);

        assertThat(result).isSameAs(expected);
        verify(repository).save(entity);
    }

    @Test
    void create_throwsCategoryAlreadyExistsWhenDuplicate() {
        CategoryRequest request = new CategoryRequest("Gaming Laptops", "High perf", true);
        when(repository.existsByNameIgnoreCaseOrSlug("Gaming Laptops", "gaming-laptops")).thenReturn(true);

        assertThatThrownBy(() -> categoryService.create(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.CATEGORY_ALREADY_EXISTS);
    }

    @Test
    void getAll_returnsSortedCategoryViews() {
        CategoryEntity c1 = CategoryEntity.builder().id(UUID.randomUUID()).name("Audio").build();
        CategoryView v1 = mock(CategoryView.class);

        when(repository.findAll(Sort.by(Sort.Direction.ASC, "name"))).thenReturn(List.of(c1));
        when(mapper.toView(c1)).thenReturn(v1);

        List<CategoryView> result = categoryService.getAll();

        assertThat(result).containsExactly(v1);
    }

    @Test
    void getActiveCategories_returnsActiveViewsOnly() {
        CategoryEntity c1 = CategoryEntity.builder().id(UUID.randomUUID()).name("Audio").active(true).build();
        CategoryView v1 = mock(CategoryView.class);

        when(repository.findByActiveTrueOrderByNameAsc()).thenReturn(List.of(c1));
        when(mapper.toView(c1)).thenReturn(v1);

        List<CategoryView> result = categoryService.getActiveCategories();

        assertThat(result).containsExactly(v1);
    }

    @Test
    void getCategoryOrThrow_throwsCategoryNotFoundWhenMissing() {
        UUID categoryId = UUID.randomUUID();
        when(repository.findById(categoryId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> categoryService.getCategoryOrThrow(categoryId))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.CATEGORY_NOT_FOUND);
    }

    @Test
    void update_appliesChangesAndPublishesProjectionChangedEvent() {
        UUID categoryId = UUID.randomUUID();
        CategoryEntity existing = CategoryEntity.builder()
                .id(categoryId)
                .name("Old")
                .slug("old")
                .active(true)
                .build();
        CategoryRequest request = new CategoryRequest("New Category", "Updated desc", false);
        CategoryView expected = mock(CategoryView.class);

        when(repository.existsByNameIgnoreCaseOrSlugAndIdNot("New Category", "new-category", categoryId)).thenReturn(false);
        when(repository.findById(categoryId)).thenReturn(Optional.of(existing));
        when(repository.save(existing)).thenReturn(existing);
        when(mapper.toView(existing)).thenReturn(expected);

        CategoryView result = categoryService.update(categoryId, request);

        assertThat(result).isSameAs(expected);
        assertThat(existing.getName()).isEqualTo("New Category");
        assertThat(existing.getSlug()).isEqualTo("new-category");
        assertThat(existing.isActive()).isFalse();

        ArgumentCaptor<CategoryProjectionChangedEvent> captor =
                ArgumentCaptor.forClass(CategoryProjectionChangedEvent.class);
        verify(internalEventPublisher).publish(captor.capture());
        assertThat(captor.getValue().categoryId()).isEqualTo(categoryId);
    }

    @Test
    void update_throwsWhenDuplicateNameOrSlugExists() {
        UUID categoryId = UUID.randomUUID();
        CategoryRequest request = new CategoryRequest("Dup", "Desc", true);

        when(repository.existsByNameIgnoreCaseOrSlugAndIdNot("Dup", "dup", categoryId)).thenReturn(true);

        assertThatThrownBy(() -> categoryService.update(categoryId, request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getResponseCode())
                .isEqualTo(ResponseCode.CATEGORY_ALREADY_EXISTS);
    }

    @Test
    void delete_deletesExistingCategory() {
        UUID categoryId = UUID.randomUUID();
        CategoryEntity existing = CategoryEntity.builder().id(categoryId).name("Temp").build();

        when(repository.findById(categoryId)).thenReturn(Optional.of(existing));

        categoryService.delete(categoryId);

        verify(repository).delete(existing);
    }
}
