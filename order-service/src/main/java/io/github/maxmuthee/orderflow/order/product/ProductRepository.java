package io.github.maxmuthee.orderflow.order.product;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Page<Product> findByActiveTrue(Pageable pageable);

    boolean existsBySku(String sku);

    /**
     * Takes stock in one atomic statement. Returns 0 when there is not enough, so two
     * customers can never both buy the last kettle.
     */
    @Modifying
    @Query(value = """
            update products set stock = stock - :qty, updated_at = now()
            where id = :id and active and stock >= :qty
            """, nativeQuery = true)
    int takeStock(UUID id, int qty);

    @Modifying
    @Query(value = "update products set stock = stock + :qty, updated_at = now() where id = :id",
            nativeQuery = true)
    int returnStock(UUID id, int qty);
}
