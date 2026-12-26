package shop

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@Service
class OrderService(private val orders: OrderRepository) {
    @Transactional(readOnly = true)
    fun find(id: Long): Order {
        return orders.findById(id).orElseThrow()
    }

    @Transactional(readOnly = true)
    fun findTouched(id: Long): Order {
        val order = orders.findById(id).orElseThrow()
        order.items.size
        return order
    }
}

@RestController
class OrderController(private val service: OrderService, private val orders: OrderRepository) {
    @GetMapping("/orders/{id}/count")
    fun count(@PathVariable id: Long): Int { // lazy
        return service.find(id).items.size
    }

    @GetMapping("/orders/{id}/loaded")
    fun loaded(@PathVariable id: Long): Int {
        return service.findTouched(id).items.size
    }

    @GetMapping("/orders")
    fun all(): List<Order> = orders.findAll() // lazy
}
