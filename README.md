# Stock Keeper

An Android app for counting restaurant stock. It runs on Supabase's free plan, so 30 people can
count at the same time and everyone sees each other's updates straight away.

| Folder | What it is |
|---|---|
| `android/` | The app (Kotlin, Jetpack Compose) |
| `supabase/migrations/0001_init.sql` | The database: tables, who can read and change what, and saving counts |
| `supabase/functions/` | Adding people, PIN resets, and the WhatsApp report |
| `supabase/schedule.sql` | Runs the report every night |

## What the app does

**Everyone (staff)**
- Logs in with their own e-mail address and password. Every count is saved with their name and
  the time, and each login is recorded with the device it was made on.
- Sees the stock in four tabs: **Kitchen**, **Stall**, **FOH** and **Toilets**. The app opens on
  the person's own section; their sections come first and are marked ★. Kitchen and Stall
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
- **People**: add, edit and delete staff, managers and admins. Each person has a name, e-mail
  address, password, role, and one or more **sections** (Kitchen, Stall, FOH, Toilets). The admin
  can change any of these, set a new password when someone forgets theirs, switch a login off
  for a while, or delete the person. Deleting someone keeps the stock they counted, still showing
  their name. The app won't let the last active admin be removed, switched off or demoted.
- **WhatsApp**: the restaurant name, the group to send to, and the on/off switch for the
  10:30 pm report.

**Every night at 10:30 pm** the stock report goes to the WhatsApp group. It lists items running low
and stock that is expired or due to expire, then everything by section, then who counted today.
Each night's text is also saved in the `reports` table, marked sent or failed. If sending fails,
it tries again every 15 minutes until midnight.

**Later: predicting orders.** Every count is kept in `stock_history` (item, quantities, dates, who,
when), so that data will already be building up when the prediction feature is added.

## Setting it up

### 1. Supabase project (free)
1. Sign up at <https://supabase.com> and create a project on the **Free** plan. Pick the region
   nearest the restaurant (Mumbai for India). Note the database password somewhere safe.
2. **SQL Editor → New query**: paste all of `supabase/migrations/0001_init.sql` and run it. Then do
   the same with `0002_email_login_sections.sql`. Run the files in number order; when a later
   version adds a new file, run just that one.
3. **Authentication → Sign In / Providers**:
   - Keep **Email** turned on.
   - Turn **off** "Allow new users to sign up". Only the admin adds people, from the app.
   - "Confirm email" doesn't matter here: people the admin adds can log in straight away.
4. **Project Settings → API Keys**: copy the project URL and the **publishable** key (or the
   legacy **anon** key). Both are safe to put in the app. Never put the **secret** or
   **service_role** key in the app.

### 2. WhatsApp gateway
Meta's official WhatsApp Business API can't post into an ordinary WhatsApp group, so the report
goes through a gateway. A gateway links a phone number to WhatsApp the way WhatsApp Web does.
Two are supported:

- **Whapi.Cloud** (default): create a channel, scan the QR
  code with the restaurant's WhatsApp phone, and copy the API token. The group ID (like
  `120363012345678901@g.us`) is listed in their dashboard or by `GET /groups`.
- **Green API**: create an instance, scan the QR code, and note the
  instance ID and token. Group IDs end in `@g.us`.

Use a phone number that is in the group, and preferably not someone's personal number. These
gateways are not run by Meta, and WhatsApp can block numbers used this way, although a single
message a day is very low risk. Both have free or trial plans; check their current pricing.

### 3. Deploy the server functions
Install the [Supabase CLI](https://supabase.com/docs/guides/cli), then, from the repository folder:
```bash
supabase login
supabase link --project-ref YOUR-PROJECT-REF
supabase functions deploy admin-users --no-verify-jwt
supabase functions deploy send-report --no-verify-jwt
supabase secrets set REPORT_TIMEZONE=Asia/Kolkata WHATSAPP_PROVIDER=whapi WHATSAPP_API_TOKEN=your-token CRON_SECRET=any-long-random-text
```
For Green API, use `WHATSAPP_PROVIDER=greenapi` and also set `WHATSAPP_INSTANCE_ID`. If Green API
gives your instance its own address, set `WHATSAPP_API_BASE` to it.

`--no-verify-jwt` is needed because the functions check who is calling themselves: logged-in
admins and managers from the app, and the nightly schedule through `CRON_SECRET`.

### 4. Turn on the nightly report
Open `supabase/schedule.sql` and replace `YOUR-PROJECT-REF` and `YOUR-CRON-SECRET` (the same value
as `CRON_SECRET` above). Then run it in the SQL Editor. It calls the report function every 15
minutes. The function only sends once a day, at 22:30 in `REPORT_TIMEZONE`.

### 5. Build the app
Add your project to `android/local.properties`. Android Studio creates that file; don't commit it.
```
supabase.url=https://YOUR-PROJECT-REF.supabase.co
supabase.key=your-publishable-or-anon-key
```
Then open `android/` in Android Studio and press Run, or use the command line:
```bash
cd android && ./gradlew assembleDebug
```
The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Install it on the
restaurant's phones or tablets. For installs you can update reliably, build a signed release.

### 6. First login
1. On the login screen, tap **First-time setup: create the admin** and enter your name, e-mail
   address and a password. This works only once.
2. Log in as the admin. In **Admin → WhatsApp**, enter the restaurant name and group ID, switch
   the nightly report on, and tap **Send a test report now**.
3. **Admin → Items**: add everything staff will count.
4. **Admin → People**: add staff and managers, each with their own e-mail address, password and
   sections. Tell each person their password; they can't reset it themselves. If someone
   forgets theirs, the admin sets a new one in **Admin → People**.

## Staying on the free plan
At the time of writing, Supabase's free plan includes a 500 MB database, 5 GB of data transfer a
month, 200 live connections at once, and 500,000 function calls a month. Check
<https://supabase.com/pricing> for the current figures.
- **Data transfer** is the limit to watch. The app loads the full list once when someone logs in;
  after that only changed rows are sent. Thirty staff using it every day should use well under
  2 GB a month.
- **Inactive projects are paused.** A free project with no activity for a week is paused. Daily use
  prevents this. After a long closure, open the Supabase dashboard and press **Restore**.
- **No automatic backups** on the free plan. To keep a copy, export the tables from the dashboard
  now and then (**Table Editor → Export to CSV**), especially `stock_history`.

## Data layout (Postgres)
| Table | Contents |
|---|---|
| `profiles` | name, email, role (`STAFF`/`MANAGER`/`ADMIN`), sections, active; one row per login |
| `items` | name, area, category, source, unit, min_qty, active |
| `stock` | the latest count per item: `batches[{qty, use_by, source}]`, updated_by, updated_by_name, updated_at, version |
| `stock_history` | every count ever saved (for order prediction later) |
| `logins` | who logged in, when, and on which device |
| `settings` | restaurant_name, whatsapp_group_id, whatsapp_enabled |
| `reports` | the text of each night's report and whether it was sent |

Counts are saved only through the `save_stock` database function. It locks the item's row,
refuses the save if someone else saved first, and writes the history entry in the same step.

## Tests
```bash
cd supabase && npm test     # report formatting (Node 22.6 or newer)
```
