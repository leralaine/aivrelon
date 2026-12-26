package shop;

import jakarta.persistence.EntityManager;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

/** Paging, sorting, specifications and graphs built in code. "lazy" after a method means that it must fail. */
@Service
public class SearchService {
    private final OrderRepository orders;
    private final EntityManager entityManager;

    public SearchService(OrderRepository orders, EntityManager entityManager) {
        this.orders = orders;
        this.entityManager = entityManager;
    }

    public int page() { // lazy
        return orders.findAll(PageRequest.of(0, 10, Sort.by("status"))).getContent().get(0).getItems().size();
    }

    public int plainSpecification() { // lazy
        var page = orders.findAll(OrderSpecs.isNew(), PageRequest.of(0, 10));
        return page.stream().mapToInt(o -> o.getItems().size()).sum();
    }

    public int onlyJoined() { // lazy
        return orders.findAll(OrderSpecs.joinedOnly()).get(0).getItems().size();
    }

    public String specificationWithoutProduct() { // lazy
        var found = orders.findAll(OrderSpecs.withItems());
        return found.get(0).getItems().get(0).getProduct().getTitle();
    }

    public int pageWithFetch() {
        var page = orders.findAll(OrderSpecs.withItems(), PageRequest.of(0, 10, Sort.by("status")));
        return page.getContent().get(0).getItems().size();
    }

    public int combined() {
        Specification<Order> spec = OrderSpecs.isNew().and(OrderSpecs.withItems());
        return orders.findAll(spec, Sort.by("status")).get(0).getItems().size();
    }

    public String deepFetch() {
        var found = orders.findAll(OrderSpecs.withItemsAndProducts());
        return found.get(0).getItems().get(0).getProduct().getTitle();
    }

    public int inPlace() {
        return orders.findAll((root, query, builder) -> {
            root.fetch("items");
            return null;
        }).get(0).getItems().size();
    }

    public int graphHint(Long id) {
        var graph = entityManager.createEntityGraph(Order.class);
        graph.addAttributeNodes("items");
        return entityManager.find(Order.class, id, Map.of("jakarta.persistence.fetchgraph", graph)).getItems().size();
    }

    public String graphTooSmall(Long id) { // lazy
        var graph = entityManager.createEntityGraph(Order.class);
        graph.addAttributeNodes("items");
        var order = entityManager.find(Order.class, id, Map.of("jakarta.persistence.fetchgraph", graph));
        return order.getCustomer().getName();
    }
}
