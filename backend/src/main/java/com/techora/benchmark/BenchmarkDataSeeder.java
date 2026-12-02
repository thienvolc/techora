package com.techora.benchmark;

import com.techora.catalog.domain.valueobject.ProductStatus;
import com.techora.catalog.projection.entity.ProductReadModelEntity;
import com.techora.catalog.projection.repository.ProductReadModelRepository;
import com.techora.user.entity.UserEntity;
import com.techora.user.entity.UserRole;
import com.techora.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@Profile("benchmark")
@Order(100)
@RequiredArgsConstructor
public class BenchmarkDataSeeder implements ApplicationRunner {

    private static final String PRODUCT_SLUG_PREFIX = "benchmark-product-";
    private static final int PRODUCT_COUNT = 10_000;
    private static final int BATCH_SIZE = 1_000;
    private static final String ADMIN_USERNAME = "benchmark-admin";
    private static final String ADMIN_PASSWORD = "benchmark-admin-password";

    private final ProductReadModelRepository productReadModelRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seedBenchmarkAdmin();
        seedProductReadModels();
    }

    private void seedBenchmarkAdmin() {
        userRepository.findByUsername(ADMIN_USERNAME)
                .ifPresentOrElse(
                        this::refreshBenchmarkAdmin,
                        () -> userRepository.save(UserEntity.builder()
                                .username(ADMIN_USERNAME)
                                .passwordHash(passwordEncoder.encode(ADMIN_PASSWORD))
                                .role(UserRole.ADMIN)
                                .createdAt(Instant.now())
                                .build())
                );
    }

    private void refreshBenchmarkAdmin(UserEntity admin) {
        admin.setPasswordHash(passwordEncoder.encode(ADMIN_PASSWORD));
        admin.setRole(UserRole.ADMIN);
    }

    private void seedProductReadModels() {
        jdbcTemplate.update("delete from product_read_models where slug like ?", PRODUCT_SLUG_PREFIX + "%");

        Instant startedAt = Instant.now();
        UUID categoryId = UUID.nameUUIDFromBytes("benchmark-category".getBytes(StandardCharsets.UTF_8));
        List<ProductReadModelEntity> batch = new ArrayList<>(BATCH_SIZE);

        for (int index = 1; index <= PRODUCT_COUNT; index++) {
            batch.add(productReadModel(index, categoryId, startedAt));
            if (batch.size() == BATCH_SIZE) {
                productReadModelRepository.saveAll(batch);
                batch.clear();
            }
        }

        if (!batch.isEmpty()) {
            productReadModelRepository.saveAll(batch);
        }

        log.info("Seeded {} benchmark product read models.", PRODUCT_COUNT);
    }

    private ProductReadModelEntity productReadModel(int index, UUID categoryId, Instant now) {
        String formattedIndex = "%05d".formatted(index);
        UUID productId = UUID.nameUUIDFromBytes((PRODUCT_SLUG_PREFIX + formattedIndex).getBytes(StandardCharsets.UTF_8));

        return ProductReadModelEntity.builder()
                .productId(productId)
                .name("Benchmark Product " + formattedIndex)
                .sku("BENCH-" + formattedIndex)
                .slug(PRODUCT_SLUG_PREFIX + formattedIndex)
                .description("Product used for product detail hot-read benchmark")
                .price(BigDecimal.valueOf(10_000L + index, 2))
                .stockQuantity(100)
                .status(ProductStatus.ACTIVE)
                .categoryId(categoryId)
                .categoryName("Benchmark Category")
                .categorySlug("benchmark-category")
                .categoryDescription("Category used for product detail hot-read benchmark")
                .categoryActive(true)
                .categoryCreatedAt(now)
                .categoryUpdatedAt(now)
                .productCreatedAt(now)
                .productUpdatedAt(now)
                .build();
    }
}
