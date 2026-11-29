package com.example.orders.product;

import com.example.orders.error.ConflictException;
import com.example.orders.error.ResourceNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class ProductService {

    private static final int DEFAULT_INITIAL_STOCK = 100;

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> findAll(String query) {
        List<Product> products = (query == null || query.isBlank())
                ? productRepository.findAllByOrderByIdAsc()
                : productRepository.search(query.trim());

        return products.stream()
                .map(ProductResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductResponse findById(Long id) {
        return ProductResponse.from(getEntityById(id));
    }

    @Transactional
    public Product getEntityById(Long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));
    }

    @Transactional
    public ProductResponse createProduct(CreateProductRequest request) {
        String normalizedSku = resolveSku(request.sku(), request.name());
        if (productRepository.existsBySkuIgnoreCase(normalizedSku)) {
            throw new ConflictException("Product already exists with SKU: " + normalizedSku);
        }

        int stock = request.stockQuantity() != null ? request.stockQuantity() : DEFAULT_INITIAL_STOCK;
        Product product = new Product(
                normalizedSku,
                request.name().trim(),
                request.description() != null ? request.description().trim() : null,
                request.price(),
                stock
        );

        Product saved = productRepository.saveAndFlush(product);
        return ProductResponse.from(saved);
    }

    @Transactional
    public ProductResponse updateProduct(Long id, UpdateProductRequest request) {
        Product product = getEntityById(id);
        product.updateDetails(
                request.name().trim(),
                request.description() != null ? request.description().trim() : null,
                request.price(),
                request.stockQuantity()
        );
        Product saved = productRepository.saveAndFlush(product);
        return ProductResponse.from(saved);
    }

    @Transactional
    public void deleteProduct(Long id) {
        Product product = getEntityById(id);
        try {
            productRepository.delete(product);
            productRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("Cannot delete product with id " + id + " because it is referenced by existing orders");
        }
    }

    private String resolveSku(String rawSku, String name) {
        if (rawSku != null && !rawSku.isBlank()) {
            return rawSku.trim().toUpperCase(Locale.ROOT);
        }
        String prefix = name.replaceAll("[^A-Za-z0-9]", "")
                .toUpperCase(Locale.ROOT);
        if (prefix.length() > 6) {
            prefix = prefix.substring(0, 6);
        }
        if (prefix.isEmpty()) {
            prefix = "PROD";
        }
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        return prefix + "-" + suffix;
    }
}
