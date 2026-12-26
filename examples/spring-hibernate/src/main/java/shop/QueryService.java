package shop;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/** CrudRepository, PagingAndSortingRepository, JPQL and native queries. "lazy" after a method means that it must fail. */
@Service
public class QueryService {
    private final OrderCrudRepository crud;
    private final OrderPagingRepository paging;

    public QueryService(OrderCrudRepository crud, OrderPagingRepository paging) {
        this.crud = crud;
        this.paging = paging;
    }

    public int plain() { // lazy
        return crud.plain("new").get(0).getItems().size();
    }

    public int joined() { // lazy
        return crud.joined("new").get(0).getItems().size();
    }

    public int inSql() { // lazy
        return crud.inSql("new").get(0).getItems().size();
    }

    public int inSqlWithGraph() { // fails: a native query cannot use an entity graph
        return crud.inSqlWithGraph("new").get(0).getItems().size();
    }

    public int crudById(Long id) { // lazy
        return crud.findById(id).orElseThrow().getItems().size();
    }

    public int crudAll() { // lazy
        for (Order order : crud.findAll()) {
            return order.getItems().size();
        }
        return 0;
    }

    public int sorted() { // lazy
        return paging.findAll(Sort.by("status")).iterator().next().getItems().size();
    }

    public int pageWithoutItems() { // lazy
        return paging.withCustomer(PageRequest.of(0, 5)).getContent().get(0).getItems().size();
    }

    public String everything() {
        var order = crud.everything("new").get(0);
        return order.getCustomer().getName() + order.getItems().get(0).getProduct().getTitle();
    }

    public String pageWithCustomer() {
        return paging.withCustomer(PageRequest.of(0, 5)).getContent().get(0).getCustomer().getName();
    }
}
