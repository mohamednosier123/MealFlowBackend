# MealFlow: run it and test every feature

This guide takes you from "nothing running" to trying each part of the app with the right person. It matches the **dev profile** (demo accounts and demo data) and a **debug build** of the Android app (test-account shortcuts and the API log).

## 1. Start the server
```bash
docker compose up -d                              # PostgreSQL
SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run    # the API on port 8080, with demo accounts and demo data
```
Check it: `curl http://localhost:8080/actuator/health` should answer `{"status":"UP"}`.
Start over with clean demo data: stop the server, `docker compose down -v`, then start both again.

## 2. Connect the app to it
| Where the app runs | Server address to use |
|---|---|
| Android emulator | `http://10.0.2.2:8080/` (the default) |
| A real phone | `http://<your computer's Wi-Fi address>:8080/`, for example `http://192.168.1.20:8080/`. The phone and the computer must be on the same Wi-Fi and the computer's firewall must allow port 8080 |

On the **Sign in** screen open the server address section, type the address, press **Save**, then **Test connection**. It tells you exactly why it fails:
- `ConnectException` / "Connection refused": the server is not running there, or the address/port is wrong.
- `SocketTimeoutException`: a firewall, or the phone is on another network.
- `UnknownHostException`: a typo in the address.
- `HTTP 200`: connected. The same message now also appears in the "Cannot reach the server at ..." error, with the address it tried.

Signing out always works, even with no connection (the phone forgets the session first and tells the server if it can).

## 3. Test accounts
Password for all of them: `ChangeMe-123!`. In a debug build the Sign in screen has one-tap shortcuts for the main ones ("Test accounts").

| Account | Role | What to do with it |
|---|---|---|
| `employee@demo.local` | Employee | order food, group orders, buffet reservations, polls, recurring orders, Office Services |
| `employee2@demo.local` | Employee | the second person: join a group order, vote in a poll, owe money on the office tab |
| `vendor@demo.local` | Vendor manager | accept/prepare orders, **assign a driver**, inventory, buffets, vendor settlements |
| `driver@demo.local` | Driver | the **Deliveries** tab: pick up, move, share location, deliver |
| `admin@demo.local` | Company admin | everything above plus employees, subsidy policies, delivery location, Office settings |
| `finance@demo.local` | Finance admin | payments, settlements, reports |
| `buffet@demo.local` | Buffet operator | the **Manage** tab with buffet sessions |
| `office@demo.local` | Office boy (Office Services) | Home -> Office Services -> Office dashboard |
| `root@mealflow.local` | Super admin | create companies |

Tabs you see depend on the role: employees get Home, Restaurants, Orders, Assistant, Team, Profile; vendor manager and admin also get **Manage**; the driver gets **Deliveries**.

## 4. What the three confusing parts are
**Inventory management** keeps the restaurant's stock. A stock item such as "Falafel portions: 12 on hand, alert below 15" is linked to a menu item. When an employee orders, stock is *reserved*; when the order is delivered it is *consumed*; if the order is cancelled or rejected the reservation is *released*. At zero the dish shows as unavailable, and a low-stock alert goes to the vendor manager. "Manual increment" adds stock (a delivery from the supplier) and every change is in the movement history.

**Buffet management** is a shared meal the company organises (a team breakfast). A *session* has a vendor, a date and time, a capacity and *items* (dishes with price and quantity). Employees reserve a place from the Team tab; staff manage the session from Manage -> Buffets. An item can be linked to stock so that each attendee reserves their share ("Stock quantity per attendee").

**Delivery assignment**: when the restaurant marks an order **Ready**, a vendor manager or admin chooses which driver (an employee with the Driver role) takes it. The driver moves it through picked up, on the way, arrived, delivered and shares his location; the employee sees the driver, each step with its time, the route on a map and the estimated arrival.

## 5. Walkthroughs with the demo data
The server creates these for you: two orders from Demo Employee at Beshendy (one waiting for the restaurant, one already **Ready**), stock for foul and falafel (falafel is already below its alert level), an open buffet for tomorrow, and Office Services switched on with products.

### A. Order -> delivery (employee, vendor, driver)
1. `admin@demo.local` -> Manage -> **Delivery location**: latitude `30.0600`, longitude `31.2200`, name `Office`, Save (once).
2. `vendor@demo.local` -> Manage -> **Orders**: the first demo order is *Submitted*: press Accept, Prepare, Ready.
3. Manage -> **Delivery assignment**: the *Ready* orders are listed. Press **Assign driver**, choose *Demo Driver*, **Assign**.
4. `driver@demo.local` -> **Deliveries**: press the "Mark ..." button for each step. To simulate movement type latitude `30.0500`, longitude `31.2300` under "Update GPS coordinates" and press **Send location**; send a few different ones.
5. `employee@demo.local` -> Orders -> open that order -> **Delivery**: driver name, every step with its time, the route on the map, "Arriving in about N min", and "Delivered on ..." at the end.

### B. Inventory
1. `vendor@demo.local` -> Manage -> **Inventory management** -> choose *Beshendy*: foul 60 available, falafel 12 (below its alert of 15).
2. As `employee@demo.local` order 2 falafel. Back in inventory: 2 are now *reserved*. Accept, prepare, ready and deliver the order: they become *consumed*. Cancel another order instead: the reservation is released.
3. Try to order more than is left: the dish shows unavailable.
4. **Manual increment**: add 20 falafel with a note "supplier delivery"; open **Movement history** to see opening stock, the sale and the increment.
5. **Add stock item** example: name `Eggs`, unit `portion`, opening quantity `30`, low-stock threshold `8`, optionally the menu item ID to link it.

### C. Buffet
1. `vendor@demo.local` (or `buffet@demo.local`) -> Manage -> **Buffets**: the demo "Team breakfast buffet" (tomorrow 9-11, capacity 30) with foul, falafel and eggs.
2. Create your own: **+**, session name `Friday breakfast`, description `Foul and falafel`, capacity `20`, pick the restaurant -> **Create**. Open it and add items: `Eggs`, price `15`, quantity `40` -> **Add item**.
3. `employee@demo.local` -> **Team** -> *Available buffets*: reserve a place. It appears under *My buffet reservations*. Repeat with `employee2@demo.local` and watch the capacity go down.

### D. Team polls and recurring orders (Team tab, any employee)
- **New poll**: `employee@demo.local` -> Team -> New poll, ask where to eat (for example Beshendy against Demo Coffee Corner) and set when it closes. `employee2@demo.local` -> Team -> vote. Open the poll again as the first user to see the result. Any employee can create a poll; there is no special role.
- **Schedule** (recurring order): Team -> Schedule: choose the restaurant, the dish and a time. To see it work, set the time 2 minutes ahead; the server places the order by itself and it appears in Orders.

### E. Group order
`employee@demo.local` -> Restaurants -> a restaurant -> **Order together**: the screen shows a share code. `employee2@demo.local` -> Orders -> **Join with code**, add items, then the first user sends it to the restaurant. Items with required sizes/add-ons can be chosen per person.

### F. Office Services
If an employee sees "Office Services are not switched on for your company yet", an administrator has to switch it on: `admin@demo.local` -> Home -> **Office Services** -> **Office settings** -> turn on "Office Services are on", choose the payment options and the default credit limit, **Save**; add at least one location and a category. (The demo data already did all of this.)
1. **Order**: `employee@demo.local` -> Office Services -> Browse products: Tea x2 and Water x1, **View cart**, choose *Floor 2*, payment **Add to my account**, **Place order**.
2. `office@demo.local` -> Office Services -> **Office dashboard** -> Orders: Accept -> Start preparing -> Ready -> On the way -> Delivered.
3. `employee@demo.local` -> **My account**: *I owe 28.00 EGP*; the weekly statement lists the purchase.
4. `office@demo.local` -> Accounts -> **Collect** from Demo Employee, `20`, Cash -> the balance becomes 8. Try collecting more than is owed: it is refused.
5. **Product that is not in the list**: employee -> Request a product: name `Green tea box`, quantity `1`. Office boy -> Requests -> **Propose price** `40`. Employee opens the request -> **Approve price**. Office boy -> Start buying -> **Bought - ready** with the final price `55`: the request goes back to the employee, who must approve 55 before anything is owed. Then Ready -> Delivered: the account shows exactly 55.
6. **Stock**: office boy -> Stock tab -> *Change stock*, *Change price*, *Add a product*. Sugar is already below its minimum (low-stock chip).
7. Credit limit: admin sets the default limit; order more than the limit on the tab and the app refuses.

### G. Money: payments and restaurant settlements
- Employee -> an order -> **Settle your contribution**: Pay by cash / Deduct from payroll. A finance admin confirms cash from Manage -> **Payments**.
- `finance@demo.local` or `admin@demo.local` -> Manage -> **Vendor settlements**: pick *Beshendy*, from/to dates (date picker), commission `10`, **Preview**, **Create settlement**, **Approve**, then **Mark paid** with a reference such as `TRX-1001`. The payout is booked in the ledger.

### H. Notifications
The bell on Home. Do any status change as one user (accept an order, propose a price, collect a payment) and open the bell as the other user.

## 6. Seeing every API call
- **In the app (debug builds)**: Sign in screen or Profile -> **API log**. Each call shows method, path, status (green 2xx, orange 4xx, red 5xx or no answer), time in ms; tap one for the request and response (passwords and tokens are hidden). **Errors only** filters to failures, **Share** sends the whole log as text.
- **In Logcat**: `adb logcat -s MealFlowApi` prints one line per call.
- **On the server**: one line per call in the console, for example `GET /api/v1/orders/mine -> 200 in 12 ms from 127.0.0.1` (logger `api`; bodies and query values are never logged). Server errors (5xx) are logged as warnings. Turn it off with `REQUEST_LOG_ENABLED=false`.
When something fails, the API log entry plus the server line for the same path usually shows the cause; paste both when you ask for help.

## 7. Quick checklist
| Feature | Account(s) | Done when |
|---|---|---|
| Sign in / sign out (also offline) | any | works; sign out works with the server off |
| Order food, quote, subsidy | employee | price breakdown matches the policies |
| Accept -> ready | vendor | status changes show for the employee |
| Driver assignment and tracking | vendor, driver, employee | steps with times, map, ETA |
| Inventory | vendor, employee | reserve, consume, release, low-stock |
| Buffet | vendor/buffet, employees | reservations reduce capacity |
| Polls, recurring order | employee, employee2 | vote counted; scheduled order appears |
| Group order | employee, employee2 | both items in one order |
| Office orders and tab | employee, office, admin | balance, statement, collection |
| Product requests | employee, office | never charged before approving the price |
| Vendor settlement | finance/admin | draft -> approved -> paid |
