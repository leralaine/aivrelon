package shop

import jakarta.persistence.EntityManager
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.stereotype.Service

/** What a specification fetches is loaded together with the orders; what it only joins is not. */
object OrderSpecs {
    fun withItems(): Specification<Order> = Specification { root, _, builder ->
        root.fetch<Any, Any>("items")
        builder.conjunction()
    }

    fun withItemsAndProducts(): Specification<Order> = Specification { root, _, builder ->
        root.fetch<Any, Any>("items").fetch<Any, Any>("product")
        builder.conjunction()
    }

    fun joinedOnly(): Specification<Order> = Specification { root, _, builder ->
        root.join<Any, Any>("items")
        builder.conjunction()
    }

    fun isNew(): Specification<Order> = Specification { root, _, builder -> builder.equal(root.get<String>("status"), "new") }
}

@Service
class QueryService(private val crud: OrderCrudRepository, private val paging: OrderPagingRepository) {
    fun plain(): Int { // lazy
        return crud.plain("new")[0].items.size
    }

    fun joined(): Int { // lazy
        return crud.joined("new").first().items.size
    }

    fun inSql(): Int { // lazy
        return crud.inSql("new")[0].items.size
    }

    fun inSqlWithGraph(): Int { // fails: a native query cannot use an entity graph
        return crud.inSqlWithGraph("new")[0].items.size
    }

    fun crudById(id: Long): Int { // lazy
        return crud.findById(id).orElseThrow().items.size
    }

    fun crudAll(): Int { // lazy
        for (order in crud.findAll()) {
            return order.items.size
        }
        return 0
    }

    fun sorted(): Int { // lazy
        return paging.findAll(Sort.by("status")).iterator().next().items.size
    }

    fun pageWithoutItems(): Int { // lazy
        return paging.withCustomer(PageRequest.of(0, 5)).content[0].items.size
    }

    fun everything(): String {
        val order = crud.everything("new")[0]
        return order.customer!!.name + order.items[0].product!!.title
    }

    fun pageWithCustomer(): String {
        return paging.withCustomer(PageRequest.of(0, 5)).content[0].customer!!.name
    }
}

@Service
class SearchService(private val orders: OrderRepository, private val entityManager: EntityManager) {
    fun page(): Int { // lazy
        return orders.findAll(PageRequest.of(0, 10, Sort.by("status"))).content[0].items.size
    }

    fun plainSpecification(): Int { // lazy
        val page = orders.findAll(OrderSpecs.isNew(), PageRequest.of(0, 10))
        return page.content.sumOf { it.items.size }
    }

    fun onlyJoined(): Int { // lazy
        return orders.findAll(OrderSpecs.joinedOnly())[0].items.size
    }

    fun specificationWithoutProduct(): String { // lazy
        val found = orders.findAll(OrderSpecs.withItems())
        return found[0].items[0].product!!.title
    }

    fun pageWithFetch(): Int {
        val page = orders.findAll(OrderSpecs.withItems(), PageRequest.of(0, 10, Sort.by("status")))
        return page.content[0].items.size
    }

    fun combined(): Int {
        val spec: Specification<Order> = OrderSpecs.isNew().and(OrderSpecs.withItems())
        return orders.findAll(spec, Sort.by("status"))[0].items.size
    }

    fun deepFetch(): String {
        val found = orders.findAll(OrderSpecs.withItemsAndProducts())
        return found[0].items[0].product!!.title
    }

    fun inPlace(): Int {
        return orders.findAll { root, _, _ ->
            root.fetch<Any, Any>("items")
            null
        }[0].items.size
    }

    fun graphHint(id: Long): Int {
        val graph = entityManager.createEntityGraph(Order::class.java)
        graph.addAttributeNodes("items")
        return entityManager.find(Order::class.java, id, mapOf("jakarta.persistence.fetchgraph" to graph)).items.size
    }

    fun graphTooSmall(id: Long): String { // lazy
        val graph = entityManager.createEntityGraph(Order::class.java)
        graph.addAttributeNodes("items")
        val order = entityManager.find(Order::class.java, id, mapOf("jakarta.persistence.fetchgraph" to graph))
        return order.customer!!.name
    }
}
