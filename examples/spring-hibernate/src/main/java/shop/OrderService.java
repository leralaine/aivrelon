package shop;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private final OrderRepository orders;

    public OrderService(OrderRepository orders) {
        this.orders = orders;
    }

    @Transactional(readOnly = true)
    public Order find(Long id) {
        return orders.findById(id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public Order findTouched(Long id) {
        Order order = orders.findById(id).orElseThrow();
        order.getItems().size();
        return order;
    }
}
