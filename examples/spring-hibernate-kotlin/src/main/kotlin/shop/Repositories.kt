package shop

import java.util.Optional
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.CrudRepository
import org.springframework.data.repository.PagingAndSortingRepository

/** JPQL works with entities, so JOIN FETCH loads links. SQL of a native query never does. */
interface OrderCrudRepository : CrudRepository<Order, Long> {
    @Query("select o from Order o where o.status = ?1")
    fun plain(status: String): List<Order>

    @Query("select o from Order o join o.items i where o.status = ?1")
    fun joined(status: String): List<Order>

    @Query(
        """
        select distinct o from Order o
        left join fetch o.items i
        left join fetch i.product
        left join fetch o.customer
        where o.status = ?1
        """
    )
    fun everything(status: String): List<Order>

    @Query(value = "select o.* from orders o join item i on i.order_id = o.id where o.status = ?1", nativeQuery = true)
    fun inSql(status: String): List<Order>

    @EntityGraph(attributePaths = ["items"])
    @Query(value = "select * from orders where status = ?1", nativeQuery = true)
    fun inSqlWithGraph(status: String): List<Order>
}

interface OrderPagingRepository : PagingAndSortingRepository<Order, Long> {
    @Query(value = "select o from Order o join fetch o.customer", countQuery = "select count(o) from Order o")
    fun withCustomer(page: Pageable): Page<Order>
}

interface OrderRepository : JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {
    fun findByStatus(status: String): List<Order>

    @EntityGraph(attributePaths = ["items"])
    fun findWithItemsById(id: Long): Optional<Order>

    @EntityGraph(attributePaths = ["items", "items.product", "customer"])
    fun findFullById(id: Long): Optional<Order>

    @Query("select distinct o from Order o join fetch o.items where o.status = :status")
    fun findFetchingItems(status: String): List<Order>

    @Query("select o from Order o join fetch o.customer c where o.id = :id")
    fun findFetchingCustomer(id: Long): Optional<Order>
}
