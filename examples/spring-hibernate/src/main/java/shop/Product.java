package shop;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

@Entity
public class Product {
    @Id @GeneratedValue private Long id;
    private String title;

    protected Product() {}

    public Product(String title) {
        this.title = title;
    }

    public String getTitle() {
        return title;
    }
}
