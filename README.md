# Simple Web DB System

A multi-threaded Java client-server app. Logged-in clients place orders against a shared inventory. The server records each order in a transaction file, restocks items that run low, and broadcasts a shutdown when the transaction file reaches 10 rows.

## Files

| File | Purpose |
|------|---------|
| `Server.java` | Multi-threaded server (port 5001) |
| `Client.java` | Client with masked password input |
| `passwd.txt` | Logins: `username,password,major,instructor` |
| `customer_master_file.txt` | Master file: `Uid, full name, Address, City, State, Country, Income` |
| `inventoryfile.txt` | Inventory: `Item id,Item name,price,# in stock,Reorder date,Reorder amount` |
| `transactions.txt` | Created by the server: `Item id,Item name,#-of-orders,charged amount,shipping address,shipping date,carrier` |

## Requirements

- JDK 22 or newer (the client uses `java.lang.foreign` for Windows console mode)
- Keep all `.txt` files in the same folder as the server

## Compile

```
javac Server.java Client.java
```

## Run

Start the server first:

```
java Server
```

Then start each client in its own terminal:

```
java Client              # connects to 127.0.0.1
java Client <server-ip>  # connects to a remote server
```

Before each run, delete or empty `transactions.txt`. The server stops accepting orders once the file has 10 rows.

## Client usage

1. Log in with a username and password from `passwd.txt`. You get 3 attempts.
2. The server shows the item menu and the customer Uids.
3. Place an order: `<item-id> <#-of-orders> <Uid>`, for example `4 2 1`.
4. The server shows the amount charged. Type `pay` to pay or `cancel` to cancel.
5. After payment, the server confirms the carrier, ship date and shipping address.

| Command | Action |
|---------|--------|
| `menu` | Show the items again |
| `Over` | Disconnect |

## Server behavior

- **Login:** each client gets up to 3 attempts, checked against `passwd.txt`.
- **Multi-threading:** each client runs on its own thread. Inventory and transaction updates are synchronized so clients can't oversell an item.
- **Charge:** charged amount = #-of-orders × price from the inventory file.
- **Transactions:** each paid order is appended to `transactions.txt` with a random carrier and the current date and time.
- **Reorder:** when an item's stock drops below 3, the server adds 10, sets the reorder date to today and saves `inventoryfile.txt`.
- **Shutdown broadcast:** when the 10th transaction is written, every connected client gets a `SHUTDOWN:` message and the server closes.
- **Manual shutdown:** type `shutdown [message]` in the server console to send an out-of-order message to all clients and stop the server.