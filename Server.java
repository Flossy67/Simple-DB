import java.net.*;
import java.io.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class Server {
    private static final String USER_FILE = "passwd.txt";
    private static final String MASTER_FILE = "customer_master_file.txt";
    private static final String INVENTORY_FILE = "inventoryfile.txt";
    private static final String TRANSACTION_FILE = "transactions.txt";

    private static final int MAX_TRANSACTIONS = 10;
    private static final int REORDER_LEVEL = 3;   // reorder when stock drops below this
    private static final int REORDER_AMOUNT = 10;
    private static final String[] CARRIERS = {"FedEx", "UPS", "USPS", "DHL", "SpaceX"};
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private ServerSocket server = null;
    private final Map<String, String> users = new HashMap<>();
    private final Map<String, Customer> customers = new LinkedHashMap<>();
    private final Map<Integer, Item> inventory = new TreeMap<>();
    private final Set<ClientHandler> clients = ConcurrentHashMap.newKeySet();
    private final Random random = new Random();
    private int transactionCount;
    private volatile boolean running = true;

    // ---------- data records ----------
    static class Customer {
        String uid, name, address, city, state, country, income;
        String fullAddress() { return address + ", " + city + ", " + state + ", " + country; }
    }

    static class Item {
        int id, stock, reorderAmount;
        String name, reorderDate;
        double price;
    }

    public Server(int port) {
        loadUsers(USER_FILE);
        loadCustomers(MASTER_FILE);
        loadInventory(INVENTORY_FILE);
        transactionCount = countTransactions(TRANSACTION_FILE);
        System.out.println("Loaded " + users.size() + " logins, " + customers.size() + " customers, "
                + inventory.size() + " items, " + transactionCount + " transactions");

        if (transactionCount >= MAX_TRANSACTIONS) {
            System.out.println("Transaction file already has " + MAX_TRANSACTIONS + " rows. Clear it to start a new run.");
            return;
        }

        startConsole();

        try {
            server = new ServerSocket(port);
            System.out.println("Server started");
            System.out.println("Type 'shutdown [message]' to broadcast a shutdown to all users");

            while (running) {
                System.out.println("Waiting for a client...");
                Socket socket = server.accept();
                System.out.println("Client accepted: " + socket.getInetAddress());
                ClientHandler h = new ClientHandler(socket);
                clients.add(h);
                new Thread(h).start();
            }
        } catch (IOException i) {
            if (running) System.out.println(i);
        }
        System.out.println("Server stopped");
    }

    // ---------- file loading / saving ----------
    private void loadUsers(String file) {
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] f = line.split(",");
                if (f.length == 4) {
                    users.put(f[0].trim(), f[1].trim());
                }
            }
        } catch (IOException i) {
            System.out.println("Could not read " + file + ": " + i);
        }
    }

    // Uid, full name, Address, City, State, Country, Income
    private void loadCustomers(String file) {
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] f = line.split(",");
                if (f.length != 7) continue;
                Customer c = new Customer();
                c.uid = f[0].trim();
                c.name = f[1].trim();
                c.address = f[2].trim();
                c.city = f[3].trim();
                c.state = f[4].trim();
                c.country = f[5].trim();
                c.income = f[6].trim();
                customers.put(c.uid, c);
            }
        } catch (IOException i) {
            System.out.println("Could not read " + file + ": " + i);
        }
    }

    // Item id, Item name, price, current # in stock, Reorder date, Reorder amount
    private void loadInventory(String file) {
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] f = line.split(",");
                if (f.length != 6) continue;
                Item it = new Item();
                it.id = Integer.parseInt(f[0].trim());
                it.name = f[1].trim();
                it.price = Double.parseDouble(f[2].replace("$", "").trim());
                it.stock = Integer.parseInt(f[3].trim());
                it.reorderDate = f[4].trim();
                it.reorderAmount = Integer.parseInt(f[5].trim());
                inventory.put(it.id, it);
            }
        } catch (IOException | NumberFormatException i) {
            System.out.println("Could not read " + file + ": " + i);
        }
    }

    private void saveInventory() throws IOException {
        try (PrintWriter pw = new PrintWriter(new FileWriter(INVENTORY_FILE))) {
            for (Item it : inventory.values()) {
                pw.printf("%d,%s,$%.2f,%d,%s,%d%n",
                        it.id, it.name, it.price, it.stock, it.reorderDate, it.reorderAmount);
            }
        }
    }

    private int countTransactions(String file) {
        int n = 0;
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.isBlank()) n++;
            }
        } catch (FileNotFoundException e) {
            return 0; // file gets created on the first order
        } catch (IOException i) {
            System.out.println("Could not read " + file + ": " + i);
        }
        return n;
    }

    // Item id, Item name, #-of-orders, charged amount, shipping address, shipping date, shipping carrier
    private void appendTransaction(Item it, int qty, double amount, Customer c, String shipDate, String carrier)
            throws IOException {
        try (PrintWriter pw = new PrintWriter(new FileWriter(TRANSACTION_FILE, true))) {
            pw.printf("%d,%s,%d,%.2f,%s,%s,%s%n",
                    it.id, it.name, qty, amount, c.fullAddress(), shipDate, carrier);
        }
    }

    // ---------- shutdown broadcast ----------
    private void startConsole() {
        Thread console = new Thread(() -> {
            BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
            try {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.startsWith("shutdown")) {
                        String msg = line.substring("shutdown".length()).trim();
                        shutdown(msg.isEmpty() ? "Server is out of order. Shutting down." : msg);
                        return;
                    }
                }
            } catch (IOException ignored) {
            }
        });
        console.setDaemon(true);
        console.start();
    }

    private synchronized void shutdown(String reason) {
        if (!running) return;
        running = false;
        System.out.println("Broadcasting shutdown to " + clients.size() + " client(s): " + reason);
        for (ClientHandler h : clients) {
            h.send("SHUTDOWN: " + reason);
            h.close();
        }
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    // ---------- one thread per client ----------
    private class ClientHandler implements Runnable {
        private final Socket socket;
        private DataInputStream in;
        private DataOutputStream out;
        private String user = "?";

        // order waiting for payment
        private Item pendingItem;
        private int pendingQty;
        private Customer pendingCustomer;

        ClientHandler(Socket socket) {
            this.socket = socket;
        }

        // synchronized so a broadcast and a normal reply never interleave
        synchronized void send(String msg) {
            try {
                out.writeUTF(msg);
                out.flush();
            } catch (IOException | NullPointerException ignored) {
            }
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }

        public void run() {
            try {
                in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                out = new DataOutputStream(socket.getOutputStream());

                boolean valid = false;
                for (int attempt = 1; attempt <= 3 && !valid; attempt++) {
                    String u = in.readUTF();
                    String pass = in.readUTF();

                    if (pass.equals(users.get(u))) {
                        valid = true;
                        user = u;
                        send("Welcome to CMSC445-Comp Networking class");
                        send("You are invited to use Your Own Name Machine");
                        System.out.println(user + " logged in");
                    } else {
                        send("Only for ESU CPSC Students taking CMSC445");
                        send("You are not yet invited yet");
                        System.out.println("Failed attempt " + attempt + " for " + u);
                    }
                }

                if (valid) {
                    sendMenu();
                    sendPrompt();
                    String line = "";
                    while (running && !line.equals("Over")) {
                        line = in.readUTF().trim();
                        System.out.println(user + ": " + line);
                        if (line.equals("Over")) {
                            send("Goodbye.");
                        } else {
                            handle(line);
                        }
                    }
                }
            } catch (IOException i) {
                if (running) System.out.println(user + " disconnected: " + i);
            } finally {
                clients.remove(this);
                System.out.println("Closing connection for " + user);
                close();
            }
        }

        private void handle(String line) throws IOException {
            if (line.isEmpty()) {
                return;
            } else if (line.equalsIgnoreCase("menu")) {
                sendMenu();
            } else if (line.equalsIgnoreCase("pay")) {
                pay();
                return; // pay() sends its own prompt (or shuts the server down)
            } else if (line.equalsIgnoreCase("cancel")) {
                send(pendingItem == null ? "No order to cancel." : "Order cancelled.");
                pendingItem = null;
            } else {
                quote(line);
                return;
            }
            sendPrompt();
        }

        // Step 2: client sends "<item-id> <#-of-orders> <Uid>"
        private void quote(String line) {
            String[] f = line.split("[\\s,]+");
            int id, qty;
            try {
                if (f.length != 3) throw new NumberFormatException();
                id = Integer.parseInt(f[0]);
                qty = Integer.parseInt(f[1]);
            } catch (NumberFormatException e) {
                send("Invalid order. Format: <item-id> <#-of-orders> <Uid>   e.g. 4 2 1");
                sendPrompt();
                return;
            }

            Customer c = customers.get(f[2]);
            synchronized (Server.this) {
                Item it = inventory.get(id);
                if (it == null) {
                    send("No item with id " + id + ".");
                } else if (c == null) {
                    send("No customer with Uid " + f[2] + ".");
                } else if (qty < 1) {
                    send("#-of-orders must be at least 1.");
                } else if (qty > it.stock) {
                    send("Only " + it.stock + " " + it.name + " in stock.");
                } else {
                    pendingItem = it;
                    pendingQty = qty;
                    pendingCustomer = c;
                    send(String.format("Order: %d x %s for %s (Uid %s)", qty, it.name, c.name, c.uid));
                    send(String.format("Amount charged: $%,.2f", qty * it.price));
                    send("Type 'pay' to pay or 'cancel' to cancel.");
                    return;
                }
            }
            sendPrompt();
        }

        // Step 3: payment received -> update inventory, reorder, write transaction
        private void pay() throws IOException {
            if (pendingItem == null) {
                send("No pending order. Place an order first.");
                sendPrompt();
                return;
            }

            Item it = pendingItem;
            int qty = pendingQty;
            Customer c = pendingCustomer;
            pendingItem = null;

            double amount;
            String carrier, shipDate, reorderMsg = null;
            int txNum;
            synchronized (Server.this) {
                if (!running) return;
                if (qty > it.stock) { // another client bought it first
                    send("Sorry, only " + it.stock + " " + it.name + " left. Order cancelled.");
                    sendPrompt();
                    return;
                }

                amount = qty * it.price;
                it.stock -= qty;

                if (it.stock < REORDER_LEVEL) {
                    it.stock += REORDER_AMOUNT;
                    it.reorderAmount = REORDER_AMOUNT;
                    it.reorderDate = LocalDate.now().toString();
                    reorderMsg = "REORDER: " + it.name + " fell below " + REORDER_LEVEL + ", reordered "
                            + REORDER_AMOUNT + " on " + it.reorderDate + " (stock now " + it.stock + ")";
                    System.out.println(reorderMsg);
                }

                carrier = CARRIERS[random.nextInt(CARRIERS.length)];
                shipDate = LocalDateTime.now().format(TS);
                appendTransaction(it, qty, amount, c, shipDate, carrier);
                saveInventory();
                txNum = ++transactionCount;
            }

            System.out.printf("Transaction %d: %s paid $%.2f for %d x %s (Uid %s)%n",
                    txNum, user, amount, qty, it.name, c.uid);
            send(String.format("Payment of $%,.2f received. Thank you, %s!", amount, c.name));
            send("Shipping via " + carrier + " on " + shipDate + " to " + c.fullAddress());
            if (reorderMsg != null) send(reorderMsg);
            send("Transaction " + txNum + " of " + MAX_TRANSACTIONS + " recorded.");

            if (txNum >= MAX_TRANSACTIONS) {
                shutdown("Transaction file reached " + MAX_TRANSACTIONS + " rows. Store is closed.");
            } else {
                sendPrompt();
            }
        }

        // Step 1: menu of current items
        private void sendMenu() {
            send("");
            send("====================== CURRENT ITEMS ======================");
            send(String.format("%3s  %-38s %12s %6s", "ID", "Item", "Price", "Stock"));
            synchronized (Server.this) {
                for (Item it : inventory.values()) {
                    send(String.format("%3d  %-38s %12s %6d",
                            it.id, it.name, String.format("$%,.2f", it.price), it.stock));
                }
            }
            send("");
            StringBuilder sb = new StringBuilder("Customers (Uid): ");
            for (Customer c : customers.values()) sb.append(c.uid).append("=").append(c.name).append("  ");
            send(sb.toString().trim());
        }

        private void sendPrompt() {
            send("");
            send("Enter order as: <item-id> <#-of-orders> <Uid>   ('menu' to list items, 'Over' to quit)");
        }
    }

    public static void main(String args[]) {
        new Server(5001);
    }
}