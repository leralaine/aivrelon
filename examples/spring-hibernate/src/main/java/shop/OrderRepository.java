package shop;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface OrderRepository extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {
    List<Order> findByStatus(String status);

    @EntityGraph(attributePaths = {"items"})
    Optional<Order> findWithItemsById(Long id);

    @EntityGraph(attributePaths = {"items", "items.product", "customer"})
    Optional<Order> findFullById(Long id);

    @Query("select distinct o from Order o join fetch o.items where o.status = :status")
    List<Order> findFetchingItems(String status);

    @Query("select o from Order o join fetch o.customer c where o.id = :id")
    Optional<Order> findFetchingCustomer(Long id);
}
