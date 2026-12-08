# Stock Keeper

An Android app for counting restaurant stock. It runs on Firebase, so 30 people can count at the
same time and everyone sees each other's updates straight away.

| Folder | What it is |
|---|---|
| `android/` | The app (Kotlin, Jetpack Compose) |
| `firebase/firestore.rules` | Who can read and change what |
| `firebase/functions/` | Adding people, PIN resets, and the nightly WhatsApp report |

## What the app does

**Everyone (staff)**
- Logs in with their own username and PIN. Every count is saved with their name and the time,
  and each login is recorded with the device it was made on.
- Sees the stock in four tabs: **Kitchen**, **Stall**, **FOH** and **Toilets**. Kitchen and Stall
  are split into **Raw ingredients** and **Premade** (dosa batter, poriyal and so on).
- Taps an item to count it. They enter one line per use-by date (quantity, use-by date, and
  whether it came from the franchisor or was made onsite), so 5 tubs till Tuesday and 3 till
  Thursday are kept separately. Lines with the same date and source are added together.
- Sees all the stock (as you asked, for now).
- If two people save the same item at the same moment, the second person is told who saved first
  and can load those numbers or replace them with their own. Nothing is overwritten without anyone
  knowing.

**Manager**
- Has a **Today's stock check** screen (⚠ icon) listing:
  - items **running low**: stock that is still in date is below the item's minimum
  - expired stock that should be thrown away
  - stock to use today or tomorrow
  - items **not counted today**
  - who counted how many items today
- Can send the WhatsApp report straight away.

**Admin** (⚙ icon)
- **Items**: name, section, raw or premade, **from franchisor or made onsite**, the **unit**
  staff count in (kg, tub, packet and so on), and the "running low" minimum. Items are hidden
  rather than deleted, so their history is kept.
- **People**: add staff, managers and admins; change roles; reset PINs; switch a login off.
- **WhatsApp**: the restaurant name, the group to send to, and the on/off switch for the
  10:30 pm report.

**Every night at 10:30 pm** a Cloud Function sends the stock report to the WhatsApp group. It lists
items running low and stock that is expired or due to expire, then everything by section, then who
counted today. Each night's text is also saved in the `reports` collection, marked sent or failed.

**Later: predicting orders.** Every count is kept in `stockHistory` (item, quantities, dates, who,
when), so that data will already be building up when the prediction feature is added.

## Setting it up

### 1. Firebase project
1. Create a project at <https://console.firebase.google.com>.
2. Move it to the **Blaze** (pay-as-you-go) plan, which Cloud Functions and the nightly schedule
   need. At 30 users this should stay within the free allowance or cost a few rupees a month, but
   set a budget alert anyway.
3. **Authentication → Sign-in method**: turn on **Email/Password**. Staff never see an e-mail:
   the username `priya` is stored as `priya@stock-app.local`.
4. **Firestore Database**: create it in production mode. `asia-south1 (Mumbai)` is a good location
   for India.
5. **Project settings → Add app → Android**, package name `com.stockkeeper.app`. Download
   `google-services.json` and put it in `android/app/`.

### 2. WhatsApp gateway
Meta's official WhatsApp Business API can't post into an ordinary WhatsApp group, so the report
goes through a gateway. A gateway links a phone number to WhatsApp the way WhatsApp Web does.
Two are supported:

- **Whapi.Cloud** (default): create a channel, scan the QR code with the restaurant's WhatsApp
  phone, and copy the API token. The group ID (like `120363012345678901@g.us`) is listed in their
  dashboard or by `GET /groups`.
- **Green API**: create an instance, scan the QR code, and note the instance ID and token. Group
  IDs end in `@g.us`.

Use a phone number that is in the group, and preferably not someone's personal number. These
gateways are not run by Meta, and WhatsApp can block numbers used this way, although a single
message a day is very low risk.

### 3. Deploy the backend
```bash
npm install -g firebase-tools
firebase login
cd firebase
firebase use --add            # pick your project
cp functions/.env.example functions/.env   # set your time zone and gateway
firebase functions:secrets:set WHATSAPP_API_TOKEN
(cd functions && npm install)
firebase deploy
```
Functions run in `asia-south1`. To use another region, change `REGION` in
`functions/src/index.ts` and `FUNCTIONS_REGION` in
`android/app/src/main/java/com/stockkeeper/app/data/StockRepository.kt` to match.

### 4. Build the app
Open `android/` in Android Studio and press Run, or use the command line:
```bash
cd android && ./gradlew assembleDebug
```
The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Install it on the
restaurant's phones or tablets. For the Play Store, or for installs you can update reliably,
build a signed release.

### 5. First login
1. On the login screen, tap **First-time setup: create the admin**. This works only once.
2. Log in as the admin. In **Admin → WhatsApp**, enter the restaurant name and group ID, switch
   the nightly report on, and tap **Send a test report now**.
3. **Admin → Items**: add everything staff will count.
4. **Admin → People**: add staff and managers, each with their own username and PIN.

## Data layout (Firestore)
| Collection | Contents |
|---|---|
| `users/{uid}` | name, username, role (`STAFF`/`MANAGER`/`ADMIN`), active |
| `items/{id}` | name, area, category, source, unit, minQty, active |
| `stock/{itemId}` | the latest count: `batches[{qty, useBy, source}]`, updatedBy, updatedByName, updatedAt, version |
| `stockHistory/{id}` | every count ever saved (for order prediction later) |
| `logins/{id}` | who logged in, when, and on which device |
| `settings/app` | restaurantName, whatsappGroupId, whatsappEnabled |
| `reports/{yyyy-mm-dd}` | the text of each night's report and whether it was sent |

## Tests
```bash
cd firebase/functions && npm test     # report formatting
```
