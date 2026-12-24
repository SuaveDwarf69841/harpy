# Harpy

An Android app for running a harpist's business: bookings, clients, quotes and invoices, repertoire and set lists, packing and reminders, expenses, trips and Australian tax records. It works offline and keeps everything on the phone.

## Build

```sh
scripts/setup-android.sh                # Linux only, once
./gradlew :app:testDebugUnitTest        # tests; screenshots go to app/build/screenshots
./gradlew :app:assembleDebug            # app/build/outputs/apk/debug
```

If the Gradle download is cut off, run the command again. Kotlin, Jetpack Compose (Material 3) and Room; versions are in `gradle/libs.versions.toml`. Android 9 and later.

Release signing is read from an untracked `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Never commit keys, or real client details: sample data is invented.

## Structure

Everything is under `app/src/main/kotlin/app/harpy`.

| Folder | What is there |
| --- | --- |
| `data` | Tables (`Entities.kt`), one DAO per feature (`Daos.kt`), and `HarpyData`, a snapshot of every record |
| `domain` | Shared sums and formats, with no Android code: money, dates, financial years, invoice totals and status, time blocks and clashes |
| `ui` | Theme, `Screen` frame, list rows, form fields, `Routes`, and `HarpyRoot`, which maps routes to screens |
| `platform` | Sharing files, phone, email, maps, receipt photo storage |
| `feature/*` | One folder per feature |

`feature/home` and `feature/settings` are built. The other feature folders hold stub screens that show "Not built yet".

## How a screen works

A screen is an extension function on `HarpyScope`:

- `data` is the current `HarpyData`. It reloads after every write, so screens never query.
- `write(then = { id -> replaceWith(Routes.booking(id)) }) { bookings().save(draft) }` changes the database.
- `go(Routes.client(5))`, `replaceWith(...)`, `back()` and `backTwice()` move around.
- `today` is an epoch day.

Forms use `rememberDraft { ... }` for state, `rememberDiscardGuard(dirty, ::back)` for the back button and `SaveBar` for saving. `SettingsScreen.kt` is the example to copy. A record may be missing for a moment after a save or delete, so return early when a lookup is null.

## Conventions

- Money is `Long` cents including GST, dates are `Long` epoch days, times are `Int` minutes after midnight, distances are `Long` tenths of a kilometre.
- Income counts when a payment is received (cash basis). Only invoices with status `SENT` are owed money; quotes and drafts never count.
- Take totals and status from `HarpyData.summarise(invoice, today)`, times from `Booking.timeBlock()`, and financial years from `FinancialYear`. Don't repeat those sums.
- Put calculations in plain functions of `HarpyData` and test them. Test screens with `compose.openHarpy(route)` and look at `compose.screenshot(name)`.
- Use the components in `ui` before making new ones, and `MaterialTheme.colorScheme` or `MaterialTheme.strings` for colour, so dark mode works.
- Wording: plain Australian English, sentence case, buttons that say what they do.
- Changing a table after the first release needs a Room migration. Never add a destructive fallback.

## Working on features in parallel

One branch per feature, named `feature/<folder>`, from the latest `main`. Stay inside your own folder, your own DAO and your own tests, and add new files freely there. Keep the names and parameters of the screen functions and of `Reminders`.

| Branch | Owns |
| --- | --- |
| `feature/bookings` | `feature/bookings`, `feature/clients`, `BookingDao`, `ClientDao` |
| `feature/invoices` | `feature/invoices`, `InvoiceDao` |
| `feature/music` | `feature/music`, `MusicDao` |
| `feature/reminders` | `feature/reminders`, `PackingDao` |
| `feature/expenses` | `feature/expenses`, `platform/Receipts.kt`, `ExpenseDao` |
| `feature/tax` | `feature/tax`, `TaxDao` |

Everything else is shared: tables, `domain`, `ui`, `platform`, the manifest, Gradle files, `SampleData.kt`, Home and Settings. The integrator looks after it. Small additions there are fine if they only add; ask before renaming, removing or changing a table.

## Tax facts used

Checked in December 2026; each must be checked again every July.

- Cents per kilometre: 85c for 2023-24, 88c for 2024-25 and 2025-26, 91c for 2026-27, for at most 5,000 business km per car per year. Fuel, servicing and insurance for the car can't be claimed on top.
- The 91c rate was set for 2026-27 only. Add each new rate to `ATO_KM_RATES` in `feature/tax/TaxSums.kt`; until then the app says the rate is unconfirmed.
- GST registration is required within 21 days of turnover reaching $75,000, looking at both the last 12 months and the next 12 months.
- For that test, turnover is sales before GST, counted when the work is done rather than when it is paid for. Each 12 months is made of whole months and includes the current one.
- A tax invoice shows the seller and ABN, date, items, and GST. From $1,000 it also names the buyer. A business not registered for GST issues an "Invoice", never a "Tax invoice".
- A [clear photo of a receipt](https://www.ato.gov.au/api/public/content/0-53cc7a8e-0668-4c9d-95d7-eb841eb09c04) is accepted in place of the paper, and most records are kept for 5 years.
- A [GST credit](https://www.ato.gov.au/businesses-and-organisations/gst-excise-and-indirect-taxes/gst/claiming-gst-credits/when-you-can-claim-a-gst-credit) covers only the business share of a purchase, and needs a tax invoice when the purchase was more than $82.50.
- Cents per kilometre is only for a [car](https://www.ato.gov.au/api/public/content/f11d6a35-8153-4f7a-a84d-4598a15632b5_TaxTimeToolkit_SB_motor_vehicle_pdf), built to carry less than a tonne and fewer than nine passengers. [Parking and tolls](https://www.ato.gov.au/api/public/content/0-27f25397-ff76-467b-9b9a-90c639267d0e) on business trips are claimed separately.
- [Everyday clothing](https://www.ato.gov.au/api/public/content/0-00a4130f-5942-4417-8517-87cc90fba7bf) worn to perform usually can't be claimed; costumes can.

Harpy organises records; it does not give tax advice.

## Credits

Alegreya Sans by Juan Pablo del Peral, Huerta Tipográfica, under the SIL Open Font License (`FONT-LICENSE.txt`).
