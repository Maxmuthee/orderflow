package io.github.maxmuthee.orderflow.order.product;

import java.util.UUID;

import io.github.maxmuthee.orderflow.common.web.ApiException;
import io.github.maxmuthee.orderflow.order.product.ProductViews.CreateProduct;
import io.github.maxmuthee.orderflow.order.product.ProductViews.ProductPage;
import io.github.maxmuthee.orderflow.order.product.ProductViews.ProductView;
import io.github.maxmuthee.orderflow.order.product.ProductViews.UpdateProduct;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    private final ProductRepository products;

    ProductService(ProductRepository products) {
        this.products = products;
    }

    @Transactional(readOnly = true)
    public ProductPage list(int page, int size) {
        var result = products.findByActiveTrue(PageRequest.of(page, size, Sort.by("name")));
        return new ProductPage(result.map(ProductView::of).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ProductView get(UUID id) {
        return products.findById(id).map(ProductView::of).orElseThrow(() -> ApiException.notFound("Product"));
    }

    @Transactional
    public ProductView create(CreateProduct req) {
        if (products.existsBySku(req.sku())) {
            throw ApiException.conflict("SKU " + req.sku() + " already exists");
        }
        return ProductView.of(products.save(new Product(req.sku(), req.name().trim(), req.priceCents(), "KES",
                req.stock())));
    }

    @Transactional
    public ProductView update(UUID id, UpdateProduct req) {
        Product p = products.findById(id).orElseThrow(() -> ApiException.notFound("Product"));
        p.update(req.name().trim(), req.priceCents(), req.stock(), req.active());
        return ProductView.of(p);
    }
}
