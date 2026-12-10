package io.github.maxmuthee.orderflow.order.product;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class ProductViews {

    private ProductViews() {
    }

    public record ProductView(UUID id, String sku, String name, long priceCents, String currency, int stock,
                              boolean active) {
        public static ProductView of(Product p) {
            return new ProductView(p.getId(), p.getSku(), p.getName(), p.getPriceCents(), p.getCurrency(),
                    p.getStock(), p.isActive());
        }
    }

    /** One page of the catalog. A concrete record (not Spring's Page) so it can be cached as JSON. */
    public record ProductPage(List<ProductView> content, int page, int size, long totalElements, int totalPages) {
    }

    public record CreateProduct(
            @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Z0-9-]+", message = "use A-Z, 0-9 and -") String sku,
            @NotBlank @Size(max = 200) String name,
            @Positive long priceCents,
            @Min(0) @Max(1_000_000) int stock) {
    }

    public record UpdateProduct(
            @NotBlank @Size(max = 200) String name,
            @Positive long priceCents,
            @Min(0) @Max(1_000_000) int stock,
            boolean active) {
    }
}
