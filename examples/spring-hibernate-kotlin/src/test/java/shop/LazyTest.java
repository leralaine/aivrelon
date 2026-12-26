package shop;

import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.LazyInitializationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.jpa.JpaSystemException;

@SpringBootTest
class LazyTest {
    @Autowired OrderRepository orders;
    @Autowired ReportService report;
    @Autowired OrderController controller;
    @Autowired SearchService search;
    @Autowired QueryService queries;
    @Autowired ObjectMapper json;
    Long id;

    @BeforeEach
    void fill() {
        orders.deleteAll();
        var order = new Order("new", new Customer("Ann"));
        order.getItems().add(new Item(new Product("Tea")));
        id = orders.save(order).getId();
    }

    @Test
    void theseFail() {
        fails(() -> report.typedVariable(id));
        fails(() -> report.inferredVariable(id));
        fails(() -> report.chain(id));
        fails(() -> report.loop());
        fails(() -> report.lambda());
        fails(() -> report.entityMethod(id));
        fails(() -> report.graphWithoutProduct(id));
        fails(() -> report.joinedSomethingElse(id));
        fails(() -> report.helper(id));
        fails(() -> report.selfCall(id));
        fails(() -> controller.count(id));
        fails(() -> queries.plain());
        fails(() -> queries.joined());
        fails(() -> queries.inSql());
        assertThrows(JpaSystemException.class, () -> queries.inSqlWithGraph());
        fails(() -> queries.crudById(id));
        fails(() -> queries.crudAll());
        fails(() -> queries.sorted());
        fails(() -> queries.pageWithoutItems());
        fails(() -> search.page());
        fails(() -> search.plainSpecification());
        fails(() -> search.onlyJoined());
        fails(() -> search.specificationWithoutProduct());
        fails(() -> search.graphTooSmall(id));
        assertThrows(Exception.class, () -> json.writeValueAsString(controller.all()));
    }

    @Test
    void theseWork() {
        report.insideTransaction(id);
        report.entityGraph(id);
        report.fullGraph(id);
        report.joinFetch();
        report.onlyTheId(id);
        report.template(id);
        controller.loaded(id);
        queries.everything();
        queries.pageWithCustomer();
        search.pageWithFetch();
        search.combined();
        search.deepFetch();
        search.inPlace();
        search.graphHint(id);
    }

    private static void fails(Executable call) {
        assertThrows(LazyInitializationException.class, call);
    }
}
