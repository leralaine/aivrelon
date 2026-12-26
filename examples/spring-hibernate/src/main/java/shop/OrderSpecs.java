package shop;

import org.springframework.data.jpa.domain.Specification;

/** What a specification fetches is loaded together with the orders; what it only joins is not. */
public final class OrderSpecs {
    private OrderSpecs() {}

    public static Specification<Order> withItems() {
        return (root, query, builder) -> {
            root.fetch("items");
            return builder.conjunction();
        };
    }

    public static Specification<Order> withItemsAndProducts() {
        return (root, query, builder) -> {
            root.fetch("items").fetch("product");
            return builder.conjunction();
        };
    }

    public static Specification<Order> joinedOnly() {
        return (root, query, builder) -> {
            root.join("items");
            return builder.conjunction();
        };
    }

    public static Specification<Order> isNew() {
        return (root, query, builder) -> builder.equal(root.get("status"), "new");
    }
}
