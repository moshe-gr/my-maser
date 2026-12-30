# Category: Room database

Category id: `room`
Mission: protect the user's stored records — entity/schema changes, migrations, DAO queries, transactions.

## App specifics

- `HistoryDb` (`data/HistoryDb.kt`), file `history.db`, **version 11**, entities `History`, `ExchangeRate` (composite PK `epochDay`+`currency`), `PendingImport` (PK `messageId`).
- Migrations are `AutoMigration(from, to[, spec])`; specs: `DropAttachments` (`@DeleteColumn`), `MarkTaxOnlyAsCredit` (data fix in `onPostMigrate`). `MakeAmountsExact` (10→11, no change of schema: amounts stored as `Float`s become what was typed, see `withoutFloatNoise`). 8→9 and 9→10 only add columns, with defaults or nullable.
- Schemas exported by KSP to `app/schemas/com.example.mymaser.data.HistoryDb/<version>.json` and must be committed; the androidTest source set reads them.
- `HistoryMigrationTest` (androidTest, `MigrationTestHelper`) covers data-changing migrations.
- **No `fallbackToDestructiveMigration`** — on purpose. `HistoryDb.getInstance` double-checked singleton with `applicationContext`.
- DAOs: `suspend` writes, `Flow` reads (`observeAll`), `suspend` snapshot reads (`getAll`). `insertAll(… REPLACE)` returns row ids; `HistoryRepository.insertAll` maps to `Int`.
- `PendingImport` status strings are interpolated into `@Query` SQL via `const val`s; one unused column (`subject`) was kept to avoid a version bump.
- `MultiCurrencyMigration` is a one-time **data** migration driven by a DataStore flag, not a Room migration.

- `FinanceDb` (`finance/data/FinanceDb.kt`), file `finance.db`, **version 6**, opened with SQLCipher's `SQLCipherDriver`; entities `Account`, `Statement`, `Txn`, `StatementLayout`, `ShopRule`, `Budget`, `Goal`, `Holding`, `BalancePoint`, `LoanTerms`, `LoanPlan`, `LoanPayment`, `LoanDetails`, `Payslip`, `PayDeposit`, `DocumentDetail`. Same rules: exported schema, `AutoMigration`, never destructive. A backup file is this same database under the user's password, so an old backup goes through the same migrations.

## Checklist

**Schema & migrations**
- Any change to an `@Entity` (field added/removed/renamed/type changed, `@ColumnInfo`, `@PrimaryKey`, indices, a new entity) **without** a version bump and a matching `AutoMigration` → the app crashes on open for every existing user (Critical).
- New non-null column without `@ColumnInfo(defaultValue = "…")` (AutoMigration needs it) or with a default that doesn't match the Kotlin default (e.g. Kotlin `10f`, SQL `"10"` — keep them in sync).
- Renamed/deleted columns or tables without `@RenameColumn`/`@DeleteColumn`/`@RenameTable`/`@DeleteTable` spec — AutoMigration would treat a rename as drop+add (data loss, Critical).
- Data that must be transformed on upgrade (back-filling a flag, splitting a column) without `onPostMigrate` — and without a `HistoryMigrationTest` case.
- New `app/schemas/.../<n>.json` missing from the change (the review scope lists schema files separately), or an existing schema JSON edited by hand.
- `fallbackToDestructiveMigration*`, `allowMainThreadQueries`, or `createFromAsset` added.
- `exportSchema` turned off; `room.schemaLocation` changed.
- Version bumped twice in one change, or skipped numbers without migrations for each step.

**DAO & queries**
- Multi-statement writes that must be atomic (insert several entries for one import, delete + insert, mark emails done + save entries) not in one `@Transaction` / `withWriteTransaction` / single `insertAll` — a crash between them leaves half an import.
- `OnConflictStrategy.REPLACE` on a table with auto-generated ids where a conflict means "the user edited it" — REPLACE deletes and re-inserts (new row, same id only if provided); check undo/restore paths restoring with the original id intentionally.
- `IN (:ids)` with very long lists (SQLite variable limit 999/32766) — Gmail `knownIds` with `MAX_RESULTS = 100` is fine; flag new unbounded lists.
- SQL strings built with interpolation of anything but `const val`s.
- Non-suspend, non-Flow DAO methods (blocking) added.
- Queries whose `ORDER BY` the caller relies on (`observeAll` is `timeStamp DESC`) changed or dropped.
- Flow queries over whole tables feeding expensive recomputation (note for `performance`).

## Evidence

Cite the entity diff, `HistoryDb.version`, the `autoMigrations` list and the schema files present. Critical for any path that fails to open the DB on upgrade or loses rows; Warning for missing `@Transaction`, missing migration test, default mismatch; Nit for naming/ordering.

## Avoid false positives

- In-memory/test databases.
- The kept-but-unused `PendingImport.subject` column (documented).
- Columns added with a correct default and AutoMigration in the same change.
