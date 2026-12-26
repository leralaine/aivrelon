package shop;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Every method is called once by LazyTest. "lazy" after a method means that it must fail. */
@Service
public class ReportService {
    private final OrderRepository orders;
    private final TransactionTemplate transaction;

    public ReportService(OrderRepository orders, TransactionTemplate transaction) {
        this.orders = orders;
        this.transaction = transaction;
    }

    public int typedVariable(Long id) { // lazy
        Order order = orders.findById(id).orElseThrow();
        return order.getItems().size();
    }

    public int inferredVariable(Long id) { // lazy
        var order = orders.findById(id).orElseThrow();
        return order.getItems().size();
    }

    public String chain(Long id) { // lazy
        return orders.findById(id).get().getCustomer().getName();
    }

    public int loop() { // lazy
        int total = 0;
        for (var order : orders.findAll()) {
            total += order.getItems().size();
        }
        return total;
    }

    public List<String> lambda() { // lazy
        return orders.findByStatus("new").stream().map(o -> o.getCustomer().getName()).toList();
    }

    public int entityMethod(Long id) { // lazy
        return orders.findById(id).orElseThrow().size();
    }

    public String graphWithoutProduct(Long id) { // lazy
        var order = orders.findWithItemsById(id).orElseThrow();
        return order.getItems().get(0).getProduct().getTitle();
    }

    public int joinedSomethingElse(Long id) { // lazy
        return orders.findFetchingCustomer(id).orElseThrow().getItems().size();
    }

    public int helper(Long id) { // lazy
        return count(orders.findById(id).orElseThrow());
    }

    private int count(Order order) {
        return order.getItems().size();
    }

    public int selfCall(Long id) { // lazy
        return insideTransaction(id);
    }

    @Transactional
    public int insideTransaction(Long id) {
        return count(orders.findById(id).orElseThrow());
    }

    public int entityGraph(Long id) {
        return orders.findWithItemsById(id).orElseThrow().getItems().size();
    }

    public String fullGraph(Long id) {
        var order = orders.findFullById(id).orElseThrow();
        return order.getCustomer().getName() + order.getItems().get(0).getProduct().getTitle();
    }

    public int joinFetch() {
        int total = 0;
        for (Order order : orders.findFetchingItems("new")) {
            total += order.getItems().size();
        }
        return total;
    }

    public Long onlyTheId(Long id) {
        return orders.findById(id).orElseThrow().getCustomer().getId();
    }

    public int template(Long id) {
        return transaction.execute(status -> orders.findById(id).orElseThrow().getItems().size());
    }
}
