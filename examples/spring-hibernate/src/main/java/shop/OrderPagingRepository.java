package shop;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.PagingAndSortingRepository;

public interface OrderPagingRepository extends PagingAndSortingRepository<Order, Long> {
    @Query(value = "select o from Order o join fetch o.customer", countQuery = "select count(o) from Order o")
    Page<Order> withCustomer(Pageable page);
}
