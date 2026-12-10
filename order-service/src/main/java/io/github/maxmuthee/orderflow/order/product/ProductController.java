package io.github.maxmuthee.orderflow.order.product;

import java.time.Duration;
import java.util.UUID;

import io.github.maxmuthee.orderflow.order.product.ProductViews.CreateProduct;
import io.github.maxmuthee.orderflow.order.product.ProductViews.ProductPage;
import io.github.maxmuthee.orderflow.order.product.ProductViews.ProductView;
import io.github.maxmuthee.orderflow.order.product.ProductViews.UpdateProduct;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "products")
class ProductController {

    /**
     * The catalog is public and may be up to 30 s old (the same TTL as the Redis cache here),
     * so gateways and browsers may cache it. Without this, Spring Security marks every
     * response no-store and nothing in front of the service can cache it.
     */
    private static final CacheControl PUBLIC_30S = CacheControl.maxAge(Duration.ofSeconds(30)).cachePublic();

    private final ProductService products;

    ProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping("/api/products")
    @Operation(summary = "Active products by name, paged (public)")
    ResponseEntity<ProductPage> list(@RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(PUBLIC_30S)
                .body(products.list(Math.max(page, 0), Math.clamp(size, 1, 100)));
    }

    @GetMapping("/api/products/{id}")
    @Operation(summary = "One product (public)")
    ResponseEntity<ProductView> get(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(PUBLIC_30S).body(products.get(id));
    }

    @PostMapping("/api/admin/products")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "Add a product (admin)")
    ProductView create(@Valid @RequestBody CreateProduct req) {
        return products.create(req);
    }

    @PutMapping("/api/admin/products/{id}")
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "Change a product's name, price, stock or visibility (admin)")
    ProductView update(@PathVariable UUID id, @Valid @RequestBody UpdateProduct req) {
        return products.update(id, req);
    }
}
