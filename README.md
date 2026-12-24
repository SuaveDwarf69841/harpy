# Harpy

An Android app for running a harpist's business: bookings, clients, quotes and invoices, contracts, students, sheet music and set lists, reminders, harp care, expenses, trips and Australian tax records. It works offline and keeps everything on the phone.

## Build

```sh
scripts/setup-android.sh                # Linux only, once
./gradlew :app:testDebugUnitTest        # tests; screenshots go to app/build/screenshots
./gradlew :app:assembleDebug            # app/build/outputs/apk/debug
scripts/preview.sh                      # tests, then a tap-through web preview in build/preview-page
```

If the Gradle download is cut off, run the command again. Kotlin, Jetpack Compose (Material 3) and Room; versions are in `gradle/libs.versions.toml`. Android 9 and later.

Release signing is read from an untracked `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Never commit keys, or real client details: sample data is invented.

## Structure

Everything is under `app/src/main/kotlin/app/harpy`.

| Folder | What is there |
| --- | --- |
| `data` | Tables (`Entities.kt`), one DAO per feature (`Daos.kt`), and `HarpyData`, a snapshot of every record |
| `domain` | Shared sums and formats, with no Android code: money, dates, financial years, invoice totals and status, time blocks and clashes |
| `ui` | Theme, tabs, `Screen` frame, list rows, form fields, `Routes`, and `HarpyRoot`, which maps routes to screens |
| `platform` | Sharing files, phone, email, maps, receipt photo storage |
| `feature/*` | One folder per feature |

## How a screen works

A screen is an extension function on `HarpyScope`:

- `data` is the current `HarpyData`. It reloads after every write, so screens never query.
- `write(then = { id -> replaceWith(Routes.booking(id)) }) { bookings().save(draft) }` changes the database.
- `go(Routes.client(5))`, `replaceWith(...)`, `back()`, `backTwice()` and `closeAll()` move around.
- `today` is an epoch day.

Forms use `rememberDraft { ... }` for state, `rememberDiscardGuard(dirty, ::back)` for the back button and `SaveBar` for saving. `SettingsScreen.kt` is the example to copy. A record may be missing for a moment after a save or delete, so return early when a lookup is null.

## Conventions

- Money is `Long` cents including GST, dates are `Long` epoch days, times are `Int` minutes after midnight, distances are `Long` tenths of a kilometre.
- Income counts when a payment is received (cash basis). Only invoices with status `SENT` are owed money; quotes and drafts never count.
- Take totals and status from `HarpyData.summarise(invoice, today)`, times from `Booking.timeBlock()`, and financial years from `FinancialYear`. Don't repeat those sums.
- Put calculations in plain functions of `HarpyData` and test them. Test screens with `compose.openHarpy(route)` and look at `compose.screenshot(name)`.
- Use the components in `ui` before making new ones, and `MaterialTheme.colorScheme` or `MaterialTheme.strings` for colour, so dark mode works.
- Wording: plain Australian English, sentence case, buttons that say what they do.
- Harpy 1.0 is on people's phones with database version 1. Version 2 is being built and can still change until it ships. A new column must be nullable or have `@ColumnInfo(defaultValue)`, and `HarpyMigrationTest` must keep passing. Never add a destructive fallback.
- Never set `fontFeatureSettings` to change figures in a PDF: the digits then can't be copied. The font files already have the right ones (`scripts/bake-figures.py`).
- Put a dialog with a text field in `FormDialog`: a plain `AlertDialog` never settles in tests. Give the icon of an `ExtendedFloatingActionButton` the button's name, because screen readers skip its text.

## Look

A harp in its green-lined case: deep green leads, gilt belongs to the harp, and the strings are the motif. The reasons are at the top of `ui/Theme.kt`.

- `Panel` is a card for facts. `ListRow` is a ruled line for going somewhere; give it a `string` colour for a booking (`MaterialTheme.strings.of(type)`) or something that needs attention, and `open = true` for an enquiry.
- `headline*`, `titleLarge` and `titleMedium` are the serif, for names, headings and totals. Everything else is the sans. `typography.tempo`, the slanted serif, is only for when something happens.
- `Figure` is a large amount over its label. `QuickActions` is two to four buttons side by side that turn into a list when they don't fit. `FieldPair` does the same for two short fields. Don't put your own buttons or fields in a fixed row.
- Use `TextField` with `fieldColors()` when `Field` doesn't fit, not `OutlinedTextField`.
- `Harp` draws the harp on Home and in the welcome, and `HarpShape` is its outline in centimetres, taken from a concert grand. Give it a height and it keeps its proportions. Never stretch it to fit, or use it as a chart. It belongs on the green cover: `Screen(cover = true)` and `strings.hero`. The icon files have the same outline.
- Widgets can't use the app's fonts and don't redraw at midnight, so `NextUpWidget` uses the phone's serif and names days by date.
- Red text means overdue or wrong. Always say it in words as well as colour.
- Text follows the phone's size up to twice as large. Let it wrap, and look at your screen on a 320 dp phone with `RuntimeEnvironment.setFontScale(2f)`, as `LargeTextTest` does. `LimitTextSize` is only for places that can't grow.

## Backups

One file holds the database and every folder inside `filesDir`, so a new table or folder is backed up without any work. `feature/backup` never names a table except to give it a nicer label. To keep it that way:

- Keep attached files in a folder of `filesDir`, such as `receipts`. Loose files there, `cacheDir`, SharedPreferences and `datastore` are left out.
- Give a changed file a new name instead of writing over it, as `Receipts.newName()` does.
- Keep anything that only makes sense on one phone, such as an Android calendar id, in SharedPreferences.
- Register every migration in `HarpyDb.open`, which also opens the database in an older backup, and keep its `TRUNCATE` journal.
- When a database version ships, add a backup made by it to `src/test/resources/backups`. `BackupsTest` restores every file there, and leaves one from the current version in `build/backups` to copy.
- If something outside the database has to follow a restore, call it from `afterRestore` in `Backups.kt`.

A backup without a password is a zip. With one, the zip is encrypted with AES-256-GCM under a key made by PBKDF2; the layout is at the top of `Vault.kt`. Restoring replaces everything rather than merging, and keeps what it replaced for 30 days.

## Quotes, invoices and contracts

- `feature/paper` prints all three. Build a `Paper` (the words), then `sendPaper` makes the PDF and shares it, or `PaperScreen` shows the same pages before sending. Both draw with `PaperPrinter`, so a preview can't differ from the PDF. A new layout is a `PaperStyle` and a header in `PaperPrinter`; `PaperLooksTest` prints every layout.
- The logo is a PNG in `filesDir/brand`. A new logo gets a new file name.
- A contract's clauses are stored filled in, so changing a booking or the usual wording never changes a contract. Once signed it can't be edited or deleted, only cancelled.
- Signatures are stored as strokes (`Signature`), not pictures.
- `StartingWording.kt` is a starting point, not legal advice, and the app says so. It was written in December 2026 with [Consumer Affairs Victoria's guidance](https://www.consumer.vic.gov.au/consumers-and-businesses/products-and-services/business-practices/contracts/guidance-for-tourism-businesses) in mind: keep only reasonable costs when someone cancels.
- A signature on screen needs the person's name, a clear yes to signing that way, and the date ([Electronic Transactions Act 1999](https://www.legislation.gov.au/C2004A00553), section 10).

## Tax facts used

Checked in December 2026; each must be checked again every July.

- Cents per kilometre: 85c for 2023-24, 88c for 2024-25 and 2025-26, 91c for 2026-27, for at most 5,000 business km per car per year. Fuel, servicing and insurance for the car can't be claimed on top.
- The 91c rate was set for 2026-27 only. Add each new rate to `ATO_KM_RATES` in `feature/tax/TaxSums.kt`; until then the app says the rate is unconfirmed.
- GST registration is required within 21 days of turnover reaching $75,000, looking at both the last 12 months and the next 12 months.
- For that test, turnover is sales before GST, counted when the work is done rather than when it is paid for. Each 12 months is made of whole months and includes the current one.
- The set-aside estimate uses the [resident tax rates](https://www.ato.gov.au/tax-rates-and-codes/tax-rates-australian-residents): nil to $18,200, then 15% (16% for 2024-25 and 2025-26) to $45,000, 30% to $135,000, 37% to $190,000 and 45% above. Add each new year to `RESIDENT_RATES` in `feature/tax/IncomeTax.kt`; until then the app says it used the closest year's.
- It adds the 2% Medicare levy, phased in from $28,011 (the 2025-26 figure; the next is set in May 2027). It takes off the low income offset, up to $700, and the small business income tax offset, 16% of the tax on the business's profit and at most $1,000. Study loans, family thresholds and the surcharge are left out.
- A $250 Working Australians tax offset, which covers sole traders, starts on 1 July 2027. Add it with the 2027-28 rates.
- BAS figures are on a cash basis: G1, 1A and 1B, in whole dollars with the cents left off. They are due on 28 October, 28 February, 28 April and 28 July, or the next Monday when that is a weekend.
- [Small business depreciation](https://www.ato.gov.au/businesses-and-organisations/income-deductions-and-concessions/depreciation-and-capital-expenses-and-allowances/simpler-depreciation-for-small-business): anything under $20,000 is claimed in full in the first year (from 1 July 2023, and for good from 1 July 2026). Dearer things share a pool, claimed at 15% in their first year and 30% after that, and in full once the pool is under $20,000. The other choice is effective life, by diminishing value or prime cost. Harpy doesn't suggest an effective life, because the ATO's figure for harps couldn't be confirmed.
- Something used privately before the business [loses value from the first day it is used](https://www.ato.gov.au/forms-and-instructions/depreciating-assets-guide-2024/depreciating-assets-effective-life-cost-and-decline-in-value/working-out-decline-in-value), so only what was left when business use began is claimed. Under the small business rules that value is worked out by diminishing value, the more cautious choice.
- A tax invoice shows the seller and ABN, date, items, and GST. From $1,000 it also names the buyer. A business not registered for GST issues an "Invoice", never a "Tax invoice".
- A [clear photo of a receipt](https://www.ato.gov.au/api/public/content/0-53cc7a8e-0668-4c9d-95d7-eb841eb09c04) is accepted in place of the paper, and most records are kept for 5 years.
- A [GST credit](https://www.ato.gov.au/businesses-and-organisations/gst-excise-and-indirect-taxes/gst/claiming-gst-credits/when-you-can-claim-a-gst-credit) covers only the business share of a purchase, and needs a tax invoice when the purchase was more than $82.50.
- Cents per kilometre is only for a [car](https://www.ato.gov.au/api/public/content/f11d6a35-8153-4f7a-a84d-4598a15632b5_TaxTimeToolkit_SB_motor_vehicle_pdf), built to carry less than a tonne and fewer than nine passengers. [Parking and tolls](https://www.ato.gov.au/api/public/content/0-27f25397-ff76-467b-9b9a-90c639267d0e) on business trips are claimed separately.
- [Everyday clothing](https://www.ato.gov.au/api/public/content/0-00a4130f-5942-4417-8517-87cc90fba7bf) worn to perform usually can't be claimed; costumes can.

Harpy organises records; it does not give tax advice.

## Receipts

`feature/expenses/ReceiptReading.kt` finds the amount, date, shop, GST and category in the text on a receipt, and only ever fills in empty fields on a form that the harpist then saves. The text comes from Google's ML Kit, which has its model inside the app (`platform/PhoneTextReader.kt`). The manifest takes out the internet permission that its library asks for, along with the parts that send usage statistics, so nothing leaves the phone. Tests use a stand-in for it, so try a real photo with a release build after changing its version: `proguard-rules.pro` keeps parts that it finds by name.

## Credits

Text recognition by [ML Kit](https://developers.google.com/ml-kit/terms), under Google's own terms.

Alegreya and Alegreya Sans by Juan Pablo del Peral, Huerta Tipográfica, under the SIL Open Font License (`FONT-LICENSE.txt`).
