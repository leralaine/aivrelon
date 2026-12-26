package shop

import jakarta.persistence.*

@Entity
class Customer(var name: String = "") {
    @Id @GeneratedValue var id: Long? = null
}

@Entity
class Product(var title: String = "") {
    @Id @GeneratedValue var id: Long? = null
}

@Entity
class Item(
    @ManyToOne(fetch = FetchType.LAZY, cascade = [CascadeType.ALL]) var product: Product? = null,
) {
    @Id @GeneratedValue var id: Long? = null
}

@Entity
@Table(name = "orders")
class Order(
    var status: String = "",
    @ManyToOne(fetch = FetchType.LAZY, cascade = [CascadeType.ALL]) var customer: Customer? = null,
) {
    @Id @GeneratedValue var id: Long? = null

    @OneToMany(cascade = [CascadeType.ALL])
    @JoinColumn(name = "order_id")
    var items: MutableList<Item> = mutableListOf()

    /** Reads the lazy items: safe only when they are loaded. */
    fun size(): Int {
        return items.size
    }
}
