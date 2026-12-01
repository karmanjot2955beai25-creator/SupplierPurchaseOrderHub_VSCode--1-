package com.supplierhub;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

public class Main {
    private static final Scanner sc = new Scanner(System.in);
    private static final String URL = "jdbc:sqlite:supplier_hub.db";

    enum OrderStatus { DRAFT, APPROVED, PARTIALLY_RECEIVED, COMPLETED }

    static class Supplier {
        int id; String name, phone, email, category;
        Supplier(int id, String name, String phone, String email, String category) {
            this.id = id; this.name = name; this.phone = phone; this.email = email; this.category = category;
        }
        public String toString() { return id + " | " + name + " | " + phone + " | " + email + " | " + category; }
    }

    static class OrderItem {
        int itemId, quantity, received; String product;
        double price;
        OrderItem(int itemId, String product, int quantity, double price, int received) {
            this.itemId=itemId; this.product=product; this.quantity=quantity; this.price=price; this.received=received;
        }
        int pending() { return quantity - received; }
        double total() { return quantity * price; }
        double outstanding() { return pending() * price; }
    }

    static class PurchaseOrder {
        int id, supplierId; String supplierName, expectedDate, status;
        List<OrderItem> items = new ArrayList<>();
        double total() { return items.stream().mapToDouble(OrderItem::total).sum(); }
        int pending() { return items.stream().mapToInt(OrderItem::pending).sum(); }
        double outstanding() { return items.stream().mapToDouble(OrderItem::outstanding).sum(); }
        boolean delayed() {
            return pending() > 0 && !"DRAFT".equals(status) && LocalDate.parse(expectedDate).isBefore(LocalDate.now());
        }
    }

    public static void main(String[] args) {
        try {
            initializeDatabase();
            System.out.println("\n===== SUPPLIER PURCHASE ORDER HUB =====");
            while (true) {
                System.out.println("\n1. Register Supplier\n2. View Suppliers\n3. Create Purchase Order\n4. View Orders\n5. Approve Order\n6. Record Delivery\n7. Reports\n0. Exit");
                int choice = readInt("Enter choice: ");
                try {
                    switch (choice) {
                        case 1 -> registerSupplier();
                        case 2 -> viewSuppliers();
                        case 3 -> createOrder();
                        case 4 -> viewOrders();
                        case 5 -> approveOrder();
                        case 6 -> recordDelivery();
                        case 7 -> reports();
                        case 0 -> { System.out.println("Thank you for using the application!"); return; }
                        default -> System.out.println("Invalid menu choice.");
                    }
                } catch (Exception e) { System.out.println("Error: " + e.getMessage()); }
            }
        } catch (Exception e) { System.out.println("Application could not start: " + e.getMessage()); }
    }

    private static Connection connect() throws SQLException {
        Connection con = DriverManager.getConnection(URL);
        try (Statement st = con.createStatement()) { st.execute("PRAGMA foreign_keys = ON"); }
        return con;
    }

    private static void initializeDatabase() throws SQLException {
        try (Connection con = connect(); Statement st = con.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS suppliers (supplier_id INTEGER PRIMARY KEY, name TEXT NOT NULL, phone TEXT NOT NULL, email TEXT NOT NULL, category TEXT NOT NULL)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS purchase_orders (order_id INTEGER PRIMARY KEY AUTOINCREMENT, supplier_id INTEGER NOT NULL, expected_date TEXT NOT NULL, status TEXT NOT NULL, FOREIGN KEY(supplier_id) REFERENCES suppliers(supplier_id))");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS order_items (item_id INTEGER PRIMARY KEY AUTOINCREMENT, order_id INTEGER NOT NULL, product_name TEXT NOT NULL, quantity INTEGER NOT NULL, unit_price REAL NOT NULL, received_quantity INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(order_id) REFERENCES purchase_orders(order_id))");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS deliveries (delivery_id INTEGER PRIMARY KEY AUTOINCREMENT, item_id INTEGER NOT NULL, quantity INTEGER NOT NULL, delivery_date TEXT NOT NULL, FOREIGN KEY(item_id) REFERENCES order_items(item_id))");
        }
    }

    private static void registerSupplier() throws SQLException {
        int id = readInt("Supplier ID: ");
        String name = readText("Supplier name: ");
        String phone = readText("Phone: ");
        String email = readText("Email: ");
        String category = readText("Product category: ");
        if (name.isBlank() || phone.isBlank() || category.isBlank() || !email.contains("@"))
            throw new IllegalArgumentException("Please enter all fields and a valid email.");
        try (Connection con = connect(); PreparedStatement ps = con.prepareStatement(
                "INSERT INTO suppliers VALUES (?, ?, ?, ?, ?)")) {
            ps.setInt(1,id); ps.setString(2,name); ps.setString(3,phone); ps.setString(4,email); ps.setString(5,category);
            ps.executeUpdate();
            System.out.println("Supplier registered successfully.");
        }
    }

    private static void viewSuppliers() throws SQLException {
        try (Connection con = connect(); Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM suppliers ORDER BY supplier_id")) {
            System.out.println("\nID | Name | Phone | Email | Category");
            while (rs.next()) System.out.println(new Supplier(rs.getInt("supplier_id"), rs.getString("name"), rs.getString("phone"), rs.getString("email"), rs.getString("category")));
        }
    }

    private static void createOrder() throws SQLException {
        int supplierId = readInt("Supplier ID: ");
        if (!supplierExists(supplierId)) throw new IllegalArgumentException("Supplier ID does not exist. Register supplier first.");
        LocalDate expected = LocalDate.parse(readText("Expected delivery date (YYYY-MM-DD): "));
        if (expected.isBefore(LocalDate.now())) throw new IllegalArgumentException("Expected date cannot be in the past.");
        int count = readInt("Number of products: ");
        if (count < 1) throw new IllegalArgumentException("Order must contain at least one product.");
        List<String> names = new ArrayList<>(); List<Integer> quantities = new ArrayList<>(); List<Double> prices = new ArrayList<>();
        for (int i=1; i<=count; i++) {
            System.out.println("Product " + i);
            String product = readText("Product name: ");
            int qty = readInt("Quantity: "); double price = readDouble("Unit price: ");
            if (product.isBlank() || qty <= 0 || price <= 0) throw new IllegalArgumentException("Product, quantity and price must be valid.");
            names.add(product); quantities.add(qty); prices.add(price);
        }
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                int orderId;
                try (PreparedStatement ps = con.prepareStatement("INSERT INTO purchase_orders(supplier_id, expected_date, status) VALUES(?,?, 'DRAFT')", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1,supplierId); ps.setString(2,expected.toString()); ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); orderId = keys.getInt(1); }
                }
                try (PreparedStatement ps = con.prepareStatement("INSERT INTO order_items(order_id, product_name, quantity, unit_price) VALUES(?,?,?,?)")) {
                    for (int i=0; i<names.size(); i++) { ps.setInt(1,orderId); ps.setString(2,names.get(i)); ps.setInt(3,quantities.get(i)); ps.setDouble(4,prices.get(i)); ps.addBatch(); }
                    ps.executeBatch();
                }
                con.commit(); System.out.println("Order created. Order ID: " + orderId + " | Status: DRAFT");
            } catch (Exception e) { con.rollback(); throw e; }
        }
    }

    private static void approveOrder() throws SQLException {
        int id = readInt("Order ID to approve: ");
        try (Connection con = connect(); PreparedStatement ps = con.prepareStatement("UPDATE purchase_orders SET status='APPROVED' WHERE order_id=? AND status='DRAFT'")) {
            ps.setInt(1,id);
            if (ps.executeUpdate() == 1) System.out.println("Order approved successfully.");
            else System.out.println("Order not found or it is not in DRAFT status.");
        }
    }

    private static void recordDelivery() throws SQLException {
        int orderId = readInt("Order ID: ");
        PurchaseOrder order = loadOrder(orderId);
        if (order == null) throw new IllegalArgumentException("Order not found.");
        if (!(order.status.equals("APPROVED") || order.status.equals("PARTIALLY_RECEIVED")))
            throw new IllegalArgumentException("Only APPROVED or PARTIALLY_RECEIVED orders can receive deliveries.");
        System.out.println("Item ID | Product | Pending quantity");
        for (OrderItem item : order.items) System.out.println(item.itemId + " | " + item.product + " | " + item.pending());
        Map<Integer,Integer> deliveries = new HashMap<>();
        while (true) {
            int itemId = readInt("Item ID (0 to finish): "); if (itemId == 0) break;
            int qty = readInt("Delivered quantity: ");
            if (qty <= 0) throw new IllegalArgumentException("Delivery quantity must be positive.");
            deliveries.put(itemId, deliveries.getOrDefault(itemId,0) + qty);
        }
        if (deliveries.isEmpty()) throw new IllegalArgumentException("No delivery quantity entered.");
        LocalDate date = LocalDate.parse(readText("Delivery date (YYYY-MM-DD): "));
        if (date.isAfter(LocalDate.now())) throw new IllegalArgumentException("Delivery date cannot be in the future.");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                for (Map.Entry<Integer,Integer> entry : deliveries.entrySet()) {
                    OrderItem item = order.items.stream().filter(x -> x.itemId == entry.getKey()).findFirst().orElse(null);
                    if (item == null) throw new IllegalArgumentException("Item does not belong to this order: " + entry.getKey());
                    if (entry.getValue() > item.pending()) throw new IllegalArgumentException("Excess quantity for item " + item.itemId + ". Pending: " + item.pending());
                    try (PreparedStatement ps = con.prepareStatement("UPDATE order_items SET received_quantity=received_quantity+? WHERE item_id=?")) {
                        ps.setInt(1,entry.getValue()); ps.setInt(2,item.itemId); ps.executeUpdate();
                    }
                    try (PreparedStatement ps = con.prepareStatement("INSERT INTO deliveries(item_id, quantity, delivery_date) VALUES(?,?,?)")) {
                        ps.setInt(1,item.itemId); ps.setInt(2,entry.getValue()); ps.setString(3,date.toString()); ps.executeUpdate();
                    }
                }
                int totalPending = 0;
                try (PreparedStatement ps = con.prepareStatement("SELECT COALESCE(SUM(quantity-received_quantity),0) FROM order_items WHERE order_id=?")) {
                    ps.setInt(1,orderId); try (ResultSet rs=ps.executeQuery()) { rs.next(); totalPending=rs.getInt(1); }
                }
                String newStatus = totalPending == 0 ? "COMPLETED" : "PARTIALLY_RECEIVED";
                try (PreparedStatement ps = con.prepareStatement("UPDATE purchase_orders SET status=? WHERE order_id=?")) {
                    ps.setString(1,newStatus); ps.setInt(2,orderId); ps.executeUpdate();
                }
                con.commit(); System.out.println("Delivery saved. New status: " + newStatus);
            } catch (Exception e) { con.rollback(); throw e; }
        }
    }

    private static void viewOrders() throws SQLException {
        List<PurchaseOrder> orders = loadAllOrders();
        if (orders.isEmpty()) { System.out.println("No purchase orders found."); return; }
        for (PurchaseOrder o : orders) {
            System.out.printf("\nOrder %d | Supplier: %s (ID %d) | Expected: %s | Status: %s%n", o.id,o.supplierName,o.supplierId,o.expectedDate,o.status);
            System.out.println("Item ID | Product | Ordered | Received | Pending | Unit Price");
            for (OrderItem i : o.items) System.out.printf("%d | %s | %d | %d | %d | %.2f%n",i.itemId,i.product,i.quantity,i.received,i.pending(),i.price);
            System.out.printf("Order total: %.2f | Outstanding: %.2f%n",o.total(),o.outstanding());
        }
    }

    private static void reports() throws SQLException {
        List<PurchaseOrder> orders = loadAllOrders();
        System.out.println("\n--- SUPPLIER-WISE PURCHASE TOTALS ---");
        Map<String,Double> totals = orders.stream().collect(Collectors.groupingBy(o -> o.supplierName, Collectors.summingDouble(PurchaseOrder::total)));
        if (totals.isEmpty()) System.out.println("No orders available.");
        totals.forEach((name,total) -> System.out.printf("%s : %.2f%n",name,total));
        System.out.println("\n--- PENDING DELIVERIES ---");
        orders.stream().filter(o -> o.pending() > 0).forEach(o -> System.out.printf("Order %d | %s | Pending: %d | Outstanding: %.2f | %s%n",o.id,o.supplierName,o.pending(),o.outstanding(),o.status));
        System.out.println("\n--- DELAYED ORDERS ---");
        List<PurchaseOrder> delayed = orders.stream().filter(PurchaseOrder::delayed).toList();
        if (delayed.isEmpty()) System.out.println("No delayed orders.");
        delayed.forEach(o -> System.out.printf("Order %d | %s | Expected: %s | Pending: %d%n",o.id,o.supplierName,o.expectedDate,o.pending()));
    }

    private static boolean supplierExists(int id) throws SQLException {
        try (Connection con=connect(); PreparedStatement ps=con.prepareStatement("SELECT 1 FROM suppliers WHERE supplier_id=?")) {
            ps.setInt(1,id); try (ResultSet rs=ps.executeQuery()) { return rs.next(); }
        }
    }

    private static PurchaseOrder loadOrder(int id) throws SQLException {
        try (Connection con=connect(); PreparedStatement ps=con.prepareStatement("SELECT p.*, s.name FROM purchase_orders p JOIN suppliers s ON p.supplier_id=s.supplier_id WHERE p.order_id=?")) {
            ps.setInt(1,id); try (ResultSet rs=ps.executeQuery()) { if (!rs.next()) return null; return readOrder(rs); }
        }
    }

    private static List<PurchaseOrder> loadAllOrders() throws SQLException {
        List<PurchaseOrder> list = new ArrayList<>();
        try (Connection con=connect(); Statement st=con.createStatement(); ResultSet rs=st.executeQuery("SELECT p.*, s.name FROM purchase_orders p JOIN suppliers s ON p.supplier_id=s.supplier_id ORDER BY p.order_id")) {
            while (rs.next()) list.add(readOrder(rs));
        }
        return list;
    }

    private static PurchaseOrder readOrder(ResultSet rs) throws SQLException {
        PurchaseOrder o = new PurchaseOrder();
        o.id=rs.getInt("order_id"); o.supplierId=rs.getInt("supplier_id"); o.supplierName=rs.getString("name");
        o.expectedDate=rs.getString("expected_date"); o.status=rs.getString("status");
        try (Connection con=connect(); PreparedStatement ps=con.prepareStatement("SELECT * FROM order_items WHERE order_id=?")) {
            ps.setInt(1,o.id); try (ResultSet items=ps.executeQuery()) {
                while(items.next()) o.items.add(new OrderItem(items.getInt("item_id"),items.getString("product_name"),items.getInt("quantity"),items.getDouble("unit_price"),items.getInt("received_quantity")));
            }
        }
        return o;
    }

    private static String readText(String message) { System.out.print(message); return sc.nextLine().trim(); }
    private static int readInt(String message) {
        while (true) { try { return Integer.parseInt(readText(message)); } catch (NumberFormatException e) { System.out.println("Please enter a whole number."); } }
    }
    private static double readDouble(String message) {
        while (true) { try { return Double.parseDouble(readText(message)); } catch (NumberFormatException e) { System.out.println("Please enter a valid number."); } }
    }
}
