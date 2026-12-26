package shop;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {
    private final OrderService service;
    private final OrderRepository orders;

    public OrderController(OrderService service, OrderRepository orders) {
        this.service = service;
        this.orders = orders;
    }

    @GetMapping("/orders/{id}/count")
    public int count(@PathVariable Long id) { // lazy
        return service.find(id).getItems().size();
    }

    @GetMapping("/orders/{id}/loaded")
    public int loaded(@PathVariable Long id) {
        return service.findTouched(id).getItems().size();
    }

    @GetMapping("/orders")
    public List<Order> all() { // lazy
        return orders.findAll();
    }
}
