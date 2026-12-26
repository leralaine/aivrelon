package shop

import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

@Service
class ReportService(
    private val orders: OrderRepository,
    private val transaction: TransactionTemplate,
) {
    fun typedVariable(id: Long): Int { // lazy
        val order: Order = orders.findById(id).orElseThrow()
        return order.items.size
    }

    fun inferredVariable(id: Long): Int { // lazy
        val order = orders.findByIdOrNull(id)!!
        return order.items.size
    }

    fun chain(id: Long): String { // lazy
        return orders.findById(id).get().customer!!.name
    }

    fun loop(): Int { // lazy
        var total = 0
        for (order in orders.findAll()) {
            total += order.items.size
        }
        return total
    }

    fun lambda(): List<String> { // lazy
        return orders.findByStatus("new").map { it.customer!!.name }
    }

    fun entityMethod(id: Long): Int { // lazy
        return orders.findById(id).orElseThrow().size()
    }

    fun graphWithoutProduct(id: Long): String { // lazy
        val order = orders.findWithItemsById(id).orElseThrow()
        return order.items[0].product!!.title
    }

    fun joinedSomethingElse(id: Long): Int { // lazy
        return orders.findFetchingCustomer(id).orElseThrow().items.size
    }

    fun helper(id: Long): Int { // lazy
        return count(orders.findById(id).orElseThrow())
    }

    private fun count(order: Order): Int {
        return order.items.size
    }

    fun selfCall(id: Long): Int { // lazy
        return insideTransaction(id)
    }

    @Transactional
    fun insideTransaction(id: Long): Int {
        return count(orders.findById(id).orElseThrow())
    }

    fun entityGraph(id: Long): Int {
        return orders.findWithItemsById(id).orElseThrow().items.size
    }

    fun fullGraph(id: Long): String {
        val order = orders.findFullById(id).orElseThrow()
        return "${order.customer?.name}" + order.items.first().product?.title
    }

    fun joinFetch(): Int {
        var total = 0
        orders.findFetchingItems("new").forEach { total += it.items.size }
        return total
    }

    fun onlyTheId(id: Long): Long? {
        return orders.findById(id).orElseThrow().customer?.id
    }

    fun template(id: Long): Int? {
        return transaction.execute { orders.findById(id).orElseThrow().items.size }
    }
}
