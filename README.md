# Harpy

An Android app for running a harpist's business: bookings, clients, quotes and invoices, contracts, students, sheet music and set lists, reminders, harp care, expenses, trips, follow-up messages and Australian tax records. It works offline and keeps its records on the phone. It goes online only for what the harpist connects: email, a website of their own that shows the same records on a computer, the numbers of a gig's tickets and posts, and venues on Google Maps.

## Build

```sh
scripts/setup-android.sh                # Linux only, once
./gradlew :app:testDebugUnitTest        # tests; screenshots go to app/build/screenshots
./gradlew :app:assembleDebug            # app/build/outputs/apk/debug
scripts/preview.sh                      # tests, then a tap-through web preview in build/preview-page
npm test                                # the website and its server
npx wrangler dev                        # the website on this computer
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
| `platform` | Sharing files, phone, email, maps, receipt photo storage, and the shortcuts on a long press of the app icon |
| `feature/*` | One folder per feature |

The website is in `web`: `site` is what the browser gets, `server` is the sync server, and `test` has tests that the phone shares.

## How a screen works

A screen is an extension function on `HarpyScope`:

- `data` is the current `HarpyData`. It reloads after every write, so screens never query.
- `write(then = { id -> replaceWith(Routes.booking(id)) }) { bookings().save(draft) }` changes the database.
- `delete("Expense, $supplier", files) { expenses().delete(it) }` deletes a record in a way that can be put back for a week. Use it for every deletion.
- `go(Routes.client(5))`, `replaceWith(...)`, `back()`, `backTwice()` and `closeAll()` move around.
- `today` is an epoch day.

Forms use `rememberDraft { ... }` for state, `rememberDiscardGuard(dirty, ::back)` for the back button and `SaveBar` for saving. `SettingsScreen.kt` is the example to copy. A form for a record that's already stored saves `catchUp(original, draft, stored)`, because the record may have changed on the website while the form was open. Pop-up forms do the same. On the website, `useDraft` does this when it is given the stored record, and a pop-up uses `useFilledIn`. A record may be missing for a moment after a save or delete, so return early when a lookup is null.

## Conventions

- Money is `Long` cents including GST, dates are `Long` epoch days, times are `Int` minutes after midnight, distances are `Long` tenths of a kilometre.
- Income counts when a payment is received (cash basis). Only invoices with status `SENT` are owed money; quotes and drafts never count.
- Take totals and status from `HarpyData.summarise(invoice, today)`, times from `Booking.timeBlock()`, and financial years from `FinancialYear`. Don't repeat those sums.
- Put calculations in plain functions of `HarpyData` and test them. Test screens with `compose.openHarpy(route)` and look at `compose.screenshot(name)`.
- Look a record up with `HarpyData`'s own functions, such as `invoicesCovering(bookingId)`, and never search a whole list for each record of another. `yearsOfWork()` in the tests is five busy years, and `YearsOfWorkTest` times the sums with it.
- What an invoice or quote is for is `bookingsFor(invoice)`: one booking through `Invoice.bookingId`, or several through `invoice_bookings`. `SentCopies.kt` notices when a sent one has changed, however that came about, so nothing else has to say so.
- Use the components in `ui` before making new ones, and `MaterialTheme.colorScheme` or `MaterialTheme.strings` for colour, so dark mode works.
- A choice of "Other" always asks what it is, with `OtherField` under the menu, and the words go in a column of their own. Never show a stored choice by its `label`: take its name from `data/OwnWords.kt`, such as `booking.typeName` or `expense.categoryName`, which gives the harpist's words when there are any. A new menu with "Other" in it needs both.
- What a booking can be is a list that the harpist adds to, with "Add gig" on its form. One they added is a row in `own_booking_types`, and a booking of it is an "Other" with that name as its words. So nothing else has to know about the list, and renaming or deleting one leaves its bookings alone. Read the list with `typeChoices()`, in `data/OwnWords.kt` and `words.js`, because one that was added on the phone and on the website is there twice.
- The genres of music that a client asked for work the same way, with "Add genre", a row in `own_genres`, and `genreChoices()` to read the list. A booking can have several, so it keeps their names in `genres`, one to a line: read them with `genreList`. The ones that Harpy has are `GENRES`, and songs have the same ones as tags.
- Wording: plain Australian English, sentence case, buttons that say what they do.
- Database versions 1 to 10 are on people's phones and never change. Version 11 is for Harpy 1.25, and is frozen once that is released. A new column must be nullable or have `@ColumnInfo(defaultValue)`, and `HarpyMigrationTest` must keep passing. Never add a destructive fallback.
- Never set `fontFeatureSettings` to change figures in a PDF: the digits then can't be copied. The font files already have the right ones (`scripts/bake-figures.py`).
- Put a dialog with a text field in `FormDialog`: a plain `AlertDialog` never settles in tests. Give the icon of an `ExtendedFloatingActionButton` the button's name, because screen readers skip its text.

## Undo and locked years

- `feature/undo/Undo.kt` compares every table before and after a deletion, and keeps the rows that went and the links that were cut. A new table needs no work. Give `delete` the record's files, and don't delete them yourself: `forgetDeleted` does, a week later, unless another record uses them. A form that lets go of a file while saving uses `dropFile`.
- Every `write` runs inside `keepingLockedYears`, which puts everything back if a locked financial year's figures came out different. Pass `refused` when a form has to be saved again afterwards. Anything new that changes a tax figure has to be added to `figures` in `feature/tax/YearLock.kt`.

## App lock

`feature/lock` asks for a PIN when Harpy opens or comes back. It covers the screen and doesn't encrypt anything, and the settings say so. The PIN is kept as a PBKDF2 hash in `noBackupFilesDir`, so it is never in a backup. The phone's own screen lock can take it off. The PIN has a window of its own, because a dialog that was already open would otherwise stay on top of it.

## Bank statements

`feature/bank` reads the CSV that a bank's website gives, and points at lines that match nothing in Harpy. It never counts as income or a cost. `BankGroups.kt` adds several lines from one place as expenses at once, such as a monthly subscription. Banks change their files, so `BankFile.kt` finds the columns by their names, or by what is in them. `ChooseStatementTest` goes from the button to the saved lines. When a bank's file isn't understood, add a made-up one in the same layout to `BankTest`. Never add a real statement.

## Look

A harp in its green-lined case: deep green leads, gilt belongs to the harp, and the strings are the motif. The reasons are at the top of `ui/Theme.kt`.

- `Panel` is a card for facts. `ListRow` is a ruled line for going somewhere; give it a `string` colour for a booking (`MaterialTheme.strings.of(type)`) or something that needs attention, and `open = true` for an enquiry.
- `headline*`, `titleLarge` and `titleMedium` are the serif, for names, headings and totals. Everything else is the sans. `typography.tempo`, the slanted serif, is only for when something happens.
- `Figure` is a large amount over its label. `QuickActions` is two to four buttons side by side that turn into a list when they don't fit. `FieldPair` does the same for two short fields. Don't put your own buttons or fields in a fixed row.
- Use `TextField` with `fieldColors()` when `Field` doesn't fit, not `OutlinedTextField`.
- `Harp` draws the harp on Home and in the welcome, and `HarpShape` is its outline in centimetres, taken from a concert grand. Give it a height and it keeps its proportions. Never stretch it to fit, or use it as a chart. It belongs on the green cover: `Screen(cover = true)` and `strings.hero`. The icon files have the same outline.
- The top of Home names the next three bookings, with when they start and which harp they're on, because the harpist asked for that in place of where the next one is. The place is on the booking's own page.
- `HoursStopwatch` is on Home and on Hours at home. Both show the one timer that this phone is running. The website has no timer.
- Widgets can't use the app's fonts and don't redraw at midnight, so `NextUpWidget` uses the phone's serif and names days by date.
- Red text means overdue or wrong. Always say it in words as well as colour. Only the calendar uses red for something else.
- Text follows the phone's size up to twice as large. Let it wrap, and look at your screen on a 320 dp phone with `RuntimeEnvironment.setFontScale(2f)`, as `LargeTextTest` does. Add a new screen's route to `EveryScreenTest`, which looks for words cut off, buttons a screen reader can't name and buttons too small to hit. Before a release, `./gradlew testDebugUnitTest -Ptaps --tests '*TapEverything*'` taps every button on those screens and types nonsense into every form, looking for crashes. `LimitTextSize` is only for places that can't grow.

## Calendar

The harpist asked for it to look like Google Calendar, with a confirmed booking red and an enquiry pink.

- Its colours say how sure a booking is, and come from `colourOf` in `feature/bookings/EventBlock.kt` and the top of the calendar's part of `web/site/app.css`. Finished bookings are grey and overlaps are amber. Everywhere else a booking has the colour of its kind.
- `CalendarPlan.kt` works out what goes on which day and where, for the hours, the month and the schedule. The website's own copy is `web/site/js/sums/calendar.js`. Test both when either changes (`CalendarPlanTest`, `web/test/calendar.test.mjs`).
- `EventFacts.kt` lays out everything known about a booking, and `web/site/js/screens/event.js` does the same for its page and for the card over the website's calendar.
- `feature/phonecalendar` copies bookings to a calendar on the phone in the same colours, with as many of the details as the harpist allows. It never touches an event that Harpy didn't make.
- `Booking.runningOrder` is called "Details" on the screen.
- `Booking.feeCents` is what the harpist quoted or the client proposed (`feeProposed`) while it is an enquiry, and the fee after that. A new quote, invoice or contract starts with it, and from then on goes by its own lines. It never counts as income by itself.

## Prices

The harpist plays a pedal harp and a lever harp, charges differently for them, and can bring a PA.

- A package on the price list has one price, or one for each harp. Read it with `priceOn(harp)` and set it with `byHarp`. `priceCents` is always the first of them, because that is the only one that Harpy 1.24 and older can show or change.
- What the PA costs is on the price list too, marked `isPa`. It goes on top of the fee, so a booking keeps it apart in `paCents`: null without a PA, and 0 when it's part of the fee. What the client pays before travel is `agreedCents`.
- Choosing a package copies its price to the booking, so changing the price list never changes a booking, a quote or an invoice. Choosing another harp, package or PA for a booking offers to change its open quotes and invoices (`FollowOn.kt`). A price or a line that the harpist wrote differently stays as it is.
- `feature/invoices/Prices.kt` has the rules, and the website's copy is `web/site/js/sums/prices.js`. `FiguresTest` and `web/test/figures.test.mjs` check that both come to the same.

## Originals Gigs

Gigs that the harpist puts on, such as Folk in the Yard, are planned under Projects on Home. `feature/gigs` has all of it, and the website's copy is `web/site/js/sums/gigs.js` with `screens/{gigs,musicians,demos,tickets}.js`. `FiguresTest` and `web/test/figures.test.mjs` check that both work out the same.

- A `Gig` always has a `Booking`, which holds its date, times, venue, set list and packing list, so it is in the calendar like anything else. Deleting the booking deletes the gig. The booking is `noCharge`, because no client pays for it.
- A `GigTask` is due a number of days before the gig, so the list moves when the gig does. The ones with 0 are the jobs on the day, and `dayPlan` works their times back from when the doors open. The starting lists are in `ToDoList.kt`, and a new gig copies the list of the last one of its kind.
- Demos are files in `filesDir/demos`, links, or both. The website can't attach a file to an email, so it saves them to the computer instead.
- `GigCount` is one website's numbers on one day. Ticket money is only a figure to watch, and never counts as income.
- The phone reads ticket sales from [Humanitix](https://developer.humanitix.com/v1/documentation) and a post's numbers from [Instagram](https://developers.facebook.com/docs/instagram-platform/instagram-api-with-instagram-login) twice a day. The harpist makes a key on each website and pastes it in. `GigLinks` keeps the keys in `noBackupFilesDir/gigs`, encrypted by the Android Keystore, and they never reach a backup, the sync or the website.
- Humanitix's key can read the names of the people coming. Harpy counts the tickets and keeps none of that.
- An Instagram key lasts 60 days, so Harpy renews it after a week. It only comes with a Business or Creator account.
- Facebook lets no app like this read who is going to an event, so those numbers are typed in.
- Tests use the stand-ins in `FakeWebsites.kt`. Nothing here has been tried with a real key.

## Backups

One file holds the database and every folder inside `filesDir`, so a new table or folder is backed up without any work. `feature/backup` never names a table except to give it a nicer label. To keep it that way:

- Keep attached files in a folder of `filesDir`, such as `receipts`. Loose files there, `cacheDir`, SharedPreferences and `datastore` are left out.
- Give a changed file a new name instead of writing over it, as `Receipts.newName()` does.
- Keep anything that only makes sense on one phone, such as an Android calendar id, in SharedPreferences.
- Register every migration in `HarpyDb.open`, which also opens the database in an older backup, and keep its `TRUNCATE` journal.
- When a database version ships, add a backup made by it to `src/test/resources/backups`. `BackupsTest` restores every file there, and leaves one from the current version in `build/backups` to copy.
- If something outside the database has to follow a restore, call it from `afterRestore` in `Backups.kt`.
- Keep what must never be in a backup, such as a password, in `noBackupFilesDir`. Android's own copy leaves that out too.

A backup without a password is a zip. With one, the zip is encrypted with AES-256-GCM under a key made by PBKDF2; the layout is at the top of `Vault.kt`. Restoring replaces everything rather than merging, and keeps what it replaced for 30 days.

## Website and sync

`web/site` is Harpy for a computer, and `web/server/worker.js` passes changes between it and the phone. Both run as one Cloudflare Worker, set up in `wrangler.jsonc`. Cloudflare builds it from `main` by itself once this repository is connected there, so whatever is merged goes live. Harpy doesn't sync until the harpist connects the phone, in Settings under Website and sync.

- **Every device keeps everything**, and works without a signal. The server only passes on what changed. It takes changes only from a device that has read everything before them, so all merging happens on the devices: `web/site/js/merge.js` and `feature/sync/Merge.kt`. They follow the same rules, which are at the top of both, and both are tested with `web/test/merge-cases.json`. Change them together.
- **The server can't read anything.** Records and files are encrypted with keys made from the sync code, which only the devices have (`crypt.js`, `SyncKeys.kt`, `web/test/vectors.json`). In a link the code comes after the `#`, which browsers don't send. The code and the website's address are private, so neither belongs in this repository.
- **Records go by a long random name.** `feature/sync/PhoneRecords.kt` turns a row and the numbers it points at into such a record and back. `SyncStore.kt` remembers which is which, and how each was when both sides last agreed, in a database of its own. A deleted record that comes back gets its old number and name again, so it can't be put back a second time.
- **A new table or column is synced without any work**, once `node scripts/web-schema.mjs` has told the website about it. A column that points at something without a foreign key, or that names a file, also has to go in the lists in `feature/sync/Shape.kt` and `scripts/web-schema.mjs`. `MergeTest` notices when something is missing. The website may be newer or older than the phone: what one of them doesn't know, it keeps and passes on.
- **Nothing goes in bulk by itself.** If most of the records are gone from one side, or a backup was restored, both stop until the harpist says which records to keep. What the website deletes can be put back on the phone for a week, and Home says so when something from the website changed a locked year.
- **The sums on the website** are in `web/site/js/sums`, one file for each on the phone. `FiguresTest` writes down what the phone makes of the sample records, and `web/test/figures.test.mjs` checks that the website makes the same of them. When a sum changes on the phone, change it there too.

`SyncSoakTest` makes hundreds of random changes on three devices over a connection that keeps dropping. `web/test/sync.test.mjs` does the website's side with two browsers in memory, including stopping and starting again with a new code. `web/test/actions.test.mjs` checks what the website saves, such as the invoice from an accepted quote. `./gradlew :app:testDebugUnitTest --tests '*RealWebsiteTest*' -Pwebsite=https://localhost:8787` syncs the phone's side with `npx wrangler dev --local-protocol https`.

## Quotes, invoices and contracts

- `feature/paper` prints all three, and receipts. Build a `Paper` (the words), then `sendPaper` makes the PDF and shares it, or `PaperScreen` shows it before sending, either as a `PaperSheet` that can be read on a phone or as the PDF's own pages. The pages draw with `PaperPrinter`, so they can't differ from the PDF. A new layout is a `PaperStyle`, a header in `PaperPrinter` and a top in `PaperSheet`; `PaperLooksTest` draws every layout both ways.
- `feature/invoices/InvoiceEmail.kt` has the words of the email with an invoice. The harpist can write their own in Settings (`settings.invoiceEmail`, empty for Harpy's), with parts in brackets that `fillIn` replaces for each invoice. The website's own copy is in `sums/documents.js`.
- `paperFor(form)` is a quote or invoice that isn't saved yet, for the preview in its form. `receiptPaper(payment)` is the receipt for one payment or refund, and says only what had been paid by then. Credit moved between invoices has no receipt: use `receiptsFor(invoiceId)`.
- The logo is a PNG in `filesDir/brand`. A new logo gets a new file name.
- A contract's clauses are stored filled in, so changing the usual wording never changes a contract. Once signed it can't be edited or deleted, only cancelled.
- A number isn't always one of Harpy's: an invoice sent before the harpist had Harpy keeps the one its client knows, such as 2026/14. Compare numbers, but don't read anything from them.
- What a contract is for is `bookingsUnder(contract)`: the booking it was written from, and any others on the same quote whose dates it gives.
- Moving a booking leaves its balance due date and its unsigned contract behind, another start or finish leaves the call time, sound check and sets on its invoice, giving it another client leaves its open quote or invoice with the old one, another venue leaves the old travel fee on them, and putting it right afterwards leaves the drive or hours that were logged for it, so `followOn` in `feature/bookings/FollowOn.kt` works out what should change too, and the form asks first. Use it for any other way of changing a booking.
- An invoice is for one booking (`bookingId`) or for several chosen together (`invoice_bookings`), never both. Ask `invoicesCovering(bookingId)` who charges for a booking, and `bookingsOn(invoiceId)` what an invoice covers. `withBookings` in `feature/invoices/SeveralBookings.kt` is the only thing that should write the lines for them, because it keeps the dates, the quantity and the travel fee in step.
- The client on an invoice or a contract isn't always the one who made the booking: a planner, a venue or a plan manager may pay. It stays on the booking (`withClient`), and `whose` and `occasionFor` in `InvoicePaper.kt` find words that suit whoever reads it. Use them rather than writing "your wedding", which is wrong for an agency, and for a funeral.
- A client can be a business, or work for one. `Client.name` is what the harpist calls them, and screens and messages use it. Whatever is made out to them uses `madeOutTo` in `feature/clients/ClientBusiness.kt`, their address on a paper is `addressLines`, and an invoice goes to `emailFor(invoice)`, which may be an accounts department. The website's own copy is `sums/clients.js`.
- `feature/invoices/CallsAndTimes.kt` lists on a quote or invoice how many calls it is for (a call is a rehearsal, a show or anything else the harpist was wanted for) and the call time, sound check and sets. They are for the client to read, so they never change the price. `Invoice.setTimes` holds every set, such as "1110-1155,1185-1260": read it with `sets` and write it with `withSets`. The website's own copy is `sums/calls.js`.
- What an agency or a card reader keeps from a payment is an expense on the same day (`feature/invoices/KeptFees.kt`), and the payment is the whole amount. `keptFrom(payment)` finds it by its note.
- Bookings one after another at the same place are one visit, such as a day of lessons at a school or two children in one family (`visits` in `domain/Schedule.kt`). One drive does for all of them, in the trip log, the time to leave, travel fees and what overlaps, so use `visits` rather than counting bookings. An invoice that counted each one before 1.20 goes on doing so (`WAYS_TO_COUNT_KM`).
- A lesson that is made up on another day keeps its booking (`Routes.newDayFor`), because a second one would look as if nobody had been charged for it.
- When a booking is cancelled, `toSettle` in `feature/bookings/Cancelling.kt` lists what is left over. Nothing there happens by itself: only the harpist knows what was agreed.
- Credit is money paid on an invoice beyond what it asks for. `useCredit` in `feature/invoices/Credit.kt` moves it to another invoice as two payments on the same day that point at each other (`creditInvoiceId`). Sums by invoice or by year need nothing special, because the two cancel out. Anything that goes through payments one by one, such as the bank check, must leave them out.
- The accountant's PDF prints the spreadsheet's own `Sheet`s (`TaxPages.kt`), so a new column or list shows up in both. Android can't put a JPEG in a PDF without making it about ten times bigger, so receipts are drawn as stand-ins and `TaxPdf` in `PhotoPdf.kt` swaps the photos in afterwards. If a new Android lays out its PDFs differently, the photos go in a folder in the zip instead. Check that on a real phone or emulator, because the tests have no PDF engine.
- When a confirmed booking moves or is cancelled, `toRemember` in `feature/bookings/Changes.kt` keeps what the client was told, and `toTell` writes them a message until the harpist says that they know. Save changes through `save(BookingForm)` or `cancelBookings`, which do this.
- `BookingForm.bookings(timeOff)` makes a run of bookings that steps over the harpist's time off.
- `greeting(client)` starts every message, so that it uses the name the harpist calls them by.
- Signatures are stored as strokes (`Signature`), not pictures.
- `StartingWording.kt` is a starting point, not legal advice, and the app says so. It was written in December 2026 with [Consumer Affairs Victoria's guidance](https://www.consumer.vic.gov.au/consumers-and-businesses/products-and-services/business-practices/contracts/guidance-for-tourism-businesses) in mind: keep only reasonable costs when someone cancels.
- A signature on screen needs the person's name, a clear yes to signing that way, and the date ([Electronic Transactions Act 1999](https://www.legislation.gov.au/C2004A00553), section 10).

## Tax facts used

Checked in December 2026; each must be checked again every July.

- Cents per kilometre: 85c for 2023-24, 88c for 2024-25 and 2025-26, 91c for 2026-27, for at most 5,000 business km per car per year. Fuel, servicing and insurance for the car can't be claimed on top.
- The 91c rate was set for 2026-27 only. Add each new rate to `ATO_KM_RATES` in `feature/tax/TaxSums.kt`; until then the app says the rate is unconfirmed.
- GST registration is required within 21 days of turnover reaching $75,000, looking at both the last 12 months and the next 12 months.
- For that test, turnover is sales before GST, counted when the work is done rather than when it is paid for. Each 12 months is made of whole months and includes the current one.
- Someone with a business from before Harpy has sales that aren't in these totals or in the year's tax. `startsOn` in `feature/tax/GstTurnover.kt` tells when the first one is late enough to ask about the rest.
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
- [Working from home](https://www.ato.gov.au/individuals-and-families/income-deductions-offsets-and-records/deductions-you-can-claim/work-related-deductions/working-from-home-expenses/fixed-rate-method) at the fixed rate: 67c an hour for 2022-23 and 2023-24, 70c for 2024-25 and 2025-26. No rate for 2026-27 had been found, so the app says that year's is unconfirmed; add it to `ATO_HOME_RATES` in `feature/tax/TaxSums.kt`. It needs the hours really worked, recorded at the time, and one bill of each kind. It [covers power, internet, phone, stationery and ink](https://www.ato.gov.au/businesses-and-organisations/income-deductions-and-concessions/income-and-deductions-for-business/deductions/deductions-for-home-based-business-expenses/home-based-business-expenses-sole-trader-or-partnership), so Harpy leaves phone and internet bills out of a year that claims it.
- "On the tax return" uses the names and letters of [item P8](https://www.ato.gov.au/forms-and-instructions/business-and-professional-items-schedule-2026-instructions/instructions-to-complete-the-bpi-schedule-2026/business-income-and-expenses-p8/expenses-p8) on the 2026 Business and professional items schedule. The instructions put working from home under all other expenses (P). They don't say where insurance, parking, or phone bills go, so Harpy puts those there too. Check the letters in `feature/tax/ReturnLines.kt` when each year's form comes out.
- [Paying another musician](https://www.ato.gov.au/businesses-and-organisations/super-for-employers/work-out-if-you-have-to-pay-super/super-for-sportspeople-performers-film-makers-and-related-activities) usually means paying super for them too, even when they have an ABN, unless it is a private job of under 30 hours a week or they are paid through a company, partnership or trust. Since 1 July 2026 it has to [reach their fund within 7 business days](https://www.ato.gov.au/businesses-and-organisations/small-business-newsroom/contractors-when-to-pay-super-under-payday-super) of paying their invoice. Without [an ABN on their invoice](https://www.ato.gov.au/businesses-and-organisations/hiring-and-paying-your-workers/payg-withholding/payments-you-need-to-withhold-from/withholding-from-suppliers/withholding-if-abn-not-provided), tax has to be withheld from more than $75 (excluding GST).
- Performers are [special professionals](https://www.ato.gov.au/api/public/content/0-619f9de5-666d-4c7c-8bd1-241870912ef8), whose income can be averaged once their taxable professional income first passes $2,500. The ATO works it out, but only from the amount written at [question 24](https://www.ato.gov.au/forms-and-instructions/individual-supplementary-tax-return-2026-instructions/income-questions-13-24-supplementary-tax-return-2026/24-other-income-2026) (label Z). It doesn't say whether teaching counts. The set-aside estimate leaves averaging out.
- A performer's [loss](https://www.ato.gov.au/businesses-and-organisations/income-deductions-and-concessions/losses/non-commercial-losses/offset-or-defer-the-loss-individuals-or-sole-traders/excepted-business-activities) can be taken off other income in the same year if that income is under $40,000, not counting capital gains.
- [Everyday clothing](https://www.ato.gov.au/api/public/content/0-00a4130f-5942-4417-8517-87cc90fba7bf) worn to perform usually can't be claimed; costumes can.

Harpy organises records; it does not give tax advice.

## Receipts

`feature/expenses/ReceiptReading.kt` finds the amount, date, shop, GST and category in the text on a receipt, and only ever fills in empty fields on a form that the harpist then saves. The text comes from Google's ML Kit, which has its model inside the app (`platform/PhoneTextReader.kt`). Harpy has the internet permission for what the harpist connects, so the manifest takes out the three parts of the library that would use it to send usage statistics. After changing the version, check that the merged manifest still has no `datatransport` in it, so that nothing leaves the phone. Tests use a stand-in for it, so try a real photo with a release build after changing its version: `proguard-rules.pro` keeps parts that it finds by name.

## Trips

`trips.kmTenths` is always the whole distance driven, so add it up as it is: a return trip has both ways in it already. `returnTrip` says which it was, and is null for a trip logged before Harpy 1.12 asked. The form asks for the distance each way on a return trip, because that is what a map shows, and `feature/expenses/TripSums.kt` turns one into the other. "See how far it is in Maps" sends the two addresses to Google Maps, and only when it is tapped.

## Google Maps

On a new booking or gig, typing a venue lists the places that match, and choosing one fills in the address, the travel and the return trip. `feature/maps` has all of it, and the website's copy is `web/site/js/maps.js`, `sums/drives.js` and `screens/maps.js`. It is off until the harpist pastes in a key, in Settings under Google Maps.

- `GoogleMaps` asks for [places](https://developers.google.com/maps/documentation/places/web-service/place-autocomplete), the address of one, and [the drive](https://developers.google.com/maps/documentation/routes/compute_route_directions), without a library of Google's. The website asks from the browser, so Harpy's server never sees any of it, and `web/site/_headers` lists the addresses that it may ask.
- `Drives.kt` works out what goes on the form. What the harpist typed always stays. A booking that is already there is only looked up when its address changes, or when they ask.
- Travel is rounded up to the next five minutes, in the traffic at the time they would leave. Google only knows the traffic to come, so a day that has gone is asked about as if it were ahead.
- `settings.mapsKey` syncs, so it is pasted once. Whoever has it can run up charges, so `Backups.kt` keeps it out of every backup file, and a phone that is restored keeps the one it has. Never log it.
- [Google's terms](https://cloud.google.com/maps-platform/terms/maps-service-terms) let an app keep an address from the Geocoding API, but not one from the Places API, so that is where the address comes from. They don't mention keeping a drive. Harpy keeps only the minutes and kilometres on a booking that the harpist saves, and where the start is on a map stays in memory.
- A list of Google's places always has the words "Google Maps" under it, in [the letters and colours it asks for](https://developers.google.com/maps/documentation/places/web-service/policies) where there is no room for its logo.
- Tests use `FakeGoogle.kt` and `web/test/google.mjs`. The names in what is sent and read match the definitions in Google's own libraries (`@googlemaps/routing` 3.3.1 on npm, `google-maps-geocode` 0.3.1 on PyPI, and the Places API's discovery document), but nothing here has been tried with a real key yet.

What it costs, checked in December 2026: Google's [demo key](https://developers.google.com/maps/demo-key) is free, with 100 look-ups of each kind a day, and is only for trying things out. Once a billing account is added to it, there is [no monthly fee](https://developers.google.com/maps/billing-and-pricing/pricing) for up to 5,000 drives and 10,000 of each of the others a month. The screen in Settings explains how to set a limit that stays under that, and how to restrict the key.

## Email

`feature/email` connects to the email account the harpist already has. It is off until they connect one, and nothing about it shows on other screens before that.

- No message that Harpy writes has a sign-off, because email apps put the harpist's own signature under it. They don't for an email that Harpy sends itself, and don't let Harpy read it either, so `settings.emailSignature` goes under those (`withSignature`). Text messages end with `signedOff`.
- `Mailbox` is the only way in for screens: its state, checking, reading, drafts and sending. `MailLink` is what it needs from a provider. `ProviderLink` is the usual one, over IMAP and SMTP, and `GraphLink` is the one for Outlook. Tests use `FakeProvider` and `FakeMicrosoft`; `ProviderLinkTest` and `WebTest` run the real connections against servers on the same computer.
- Only the Send button sends. `FAILED` means certainly not sent. `UNSURE` means the connection dropped after the email began to leave, and then only the harpist can send it again. The email keeps its Message-ID, so a copy in the Sent folder settles it.
- Every connection is encrypted and checks the server's certificate and name. Where a server starts plain (port 587), Harpy won't go on unless it can encrypt. Never add a way around that, and never log an address, a password or what an email says.
- It brings in the last two months, without attached files, and reads ahead only for clients. It never deletes email from the provider.
- `MailDb` is a separate database in `noBackupFilesDir/mail`, along with files waiting to be sent and the sign-in, which is encrypted by a key in the Android Keystore. None of it is in a backup, so a restore on a new phone loses unsent drafts, and the settings screen says so. Its version is frozen once released: add a migration, and keep `MailDbTest` passing.
- An email's HTML is untrusted. Screens show its words. `MailPage.kt` shows the original with no scripts, and with pictures from the internet only after a tap. Links and attached files open only on a tap, and `safeFileName` cleans the names.
- A client is matched by address, their own or the one for their invoices (`Client.addresses()`). A conversation belongs to the client's next booking after it, unless the harpist chose another.
- The mail library finds parts of itself by name, so `proguard-rules.pro` keeps them. Try sending with a release build after changing its version.

What providers allow, checked in December 2026:

- Gmail takes an [app password](https://support.google.com/accounts/answer/185833), which needs 2-Step Verification and stops working when the Google password changes. Signing in with Google's own page instead would need a Google Cloud project, and stops at 100 people until Google has reviewed Harpy.
- iCloud and Yahoo take app passwords too. Telstra, Optus and most providers of a business's own address take the usual password.
- Outlook, Hotmail and Microsoft 365 take neither. The harpist signs in on Microsoft's own page in the browser, and `Microsoft.kt` gets a key to the mailbox from it. Harpy never sees the password. That needs Harpy to be registered with Microsoft, as below. Without a `MicrosoftApp.ID`, the app says Outlook isn't ready.

Outlook goes through [Microsoft Graph](https://learn.microsoft.com/graph/outlook-mail-concept-overview) and not IMAP and SMTP, because Microsoft turns SMTP off for new personal accounts and gives nobody a way to turn it on. To send, Harpy writes a draft in the Outlook mailbox, adds its files, and then asks for that draft to be sent. A draft can only be sent once.

The registration is made by hand in the [Entra admin center](https://entra.microsoft.com), under Entra ID, App registrations:

- Supported account types: any Entra ID tenant and personal Microsoft accounts.
- Redirect URI: platform Android, package name `app.harpy.business`, and the signature hash of the release key, which is the last part of `MicrosoftApp.RETURN`. A new release key needs a new hash in both places.
- Allow public client flows: yes. No client secret and no added permissions. Harpy asks for what it needs when the harpist signs in: read and change mail, send mail, know whose mailbox it is, and stay signed in.
- The Application (client) ID goes in `MicrosoftApp.ID`. It isn't a secret.
- The Azure account behind it should have a pay-as-you-go subscription, which costs nothing while it isn't used. People report that Microsoft blocks and then deletes an account whose free trial ended about 200 days before, and Outlook would then stop working in Harpy.

## Credits

Email by [Angus Mail](https://github.com/eclipse-ee4j/angus-mail), under the Eclipse Public License 2.0, with its activation library under the Eclipse Distribution License 1.0, and [jsoup](https://jsoup.org/license), under the MIT License. Their licences go inside the app, in `META-INF`.

Text recognition by [ML Kit](https://developers.google.com/ml-kit/terms), under Google's own terms.

Alegreya and Alegreya Sans by Juan Pablo del Peral, Huerta Tipográfica, under the SIL Open Font License (`FONT-LICENSE.txt`).
