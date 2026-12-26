package shop;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

/** JPQL works with entities, so JOIN FETCH loads links. SQL of a native query never does. */
public interface OrderCrudRepository extends CrudRepository<Order, Long> {
    @Query("select o from Order o where o.status = ?1")
    List<Order> plain(String status);

    @Query("select o from Order o join o.items i where o.status = ?1")
    List<Order> joined(String status);

    @Query("""
            select distinct o from Order o
            left join fetch o.items i
            left join fetch i.product
            left join fetch o.customer
            where o.status = ?1
            """)
    List<Order> everything(String status);

    @Query(value = "select o.* from orders o join item i on i.order_id = o.id where o.status = ?1", nativeQuery = true)
    List<Order> inSql(String status);

    @EntityGraph(attributePaths = "items")
    @Query(value = "select * from orders where status = ?1", nativeQuery = true)
    List<Order> inSqlWithGraph(String status);
}
