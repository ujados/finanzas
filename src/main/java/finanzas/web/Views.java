package finanzas.web;

import finanzas.compute.BrokerUpdate;
import finanzas.compute.Forecasts.YearComparison;
import finanzas.compute.Ledger;
import finanzas.compute.Report;
import finanzas.compute.Validation;
import finanzas.fn.Fn;
import finanzas.ingest.Ingestion;
import finanzas.ingest.MyInvestorParser;
import finanzas.model.Movement;
import finanzas.model.Records.BrokerMovement;
import finanzas.model.Records.Forecast;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;
import finanzas.model.Records.TrTransaction;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Lo que se envía a la página (en JSON) y las funciones puras que lo sacan de los cálculos. */
final class Views {
    private Views() {}

    private static final int MAX_MOVEMENTS = 200;

    // ------------------------------------------------------------------ inicio
    /** {@code summary} es null mientras no haya movimientos. */
    record Overview(LocalDate today, String folder, List<String> categories, long uncategorized, boolean excelReady, Guide guide,
                    List<Source> sources, Summary summary) {}

    /** De dónde se descarga algo. {@code lastDate} es null si de ahí no se ha importado nada todavía. */
    record Source(String name, String file, LocalDate lastDate, LocalDate downloadFrom) {}

    record Summary(int year, int actualMonths, BigDecimal netWorth, LocalDate netWorthDate, BigDecimal actualSavings,
                   BigDecimal yearEndSavings, BigDecimal yearEndNetWorth, List<Warning> warnings,
                   List<ForecastRow> forecasts) {}

    record Account(String name, LocalDate lastDate, BigDecimal balance) {}

    record Warning(String name, String value, String detail) {}

    /** {@code actual}: es el resultado real del año, no una previsión. */
    record ForecastRow(LocalDate date, boolean actual, BigDecimal income, BigDecimal expenses, BigDecimal savings,
                       BigDecimal yearEndNetWorth) {
        static ForecastRow of(Forecast f, boolean actual) {
            return new ForecastRow(f.date(), actual, f.income(), f.expenses(), f.savings(), f.yearEndNetWorth());
        }
    }

    static Summary summary(Report r) {
        return new Summary(r.sim().year(), r.sim().actualMonths(),
                r.lastSnapshot().map(Snapshot::total).orElse(null), r.lastSnapshot().map(Snapshot::date).orElse(null),
                r.sim().actual().totalSavings(), r.sim().yearEnd().totalSavings(), r.sim().yearEndNetWorth(),
                r.validation().checks().stream().filter(c -> c.status() == Validation.Status.WARNING)
                        .map(c -> new Warning(c.name(), c.value(), c.detail())).toList(),
                r.forecasts().stream().findFirst().map(Views::forecasts).orElse(List.of()));
    }

    /**
     * Los bancos y los brókers que se están usando. Los bancos, desde el día siguiente al último movimiento; los brókers, desde
     * ese mismo día, porque pudo haber algo más tarde (al importar, lo repetido no se duplica).
     */
    static List<Source> sources(Ledger ledger, List<TrTransaction> transactions, List<Position> positions, List<BrokerMovement> movements) {
        Stream<Source> banks = ledger.lastDateByAccount().entrySet().stream()
                .map(e -> new Source(e.getKey(), "Movimientos de la cuenta en Excel (.xls)", e.getValue(), e.getValue().plusDays(1)));
        Stream<Source> tradeRepublic = latest(transactions.stream().map(TrTransaction::date)).stream()
                .map(d -> new Source("Trade Republic", "Transacciones en CSV", d, d));
        Optional<LocalDate> imported = latest(movements.stream().map(BrokerMovement::date));
        Stream<Source> myInvestor = imported
                .or(() -> latest(positions.stream().filter(p -> p.broker().equals(MyInvestorParser.BROKER)).map(Position::date))).stream()
                .map(d -> new Source(MyInvestorParser.BROKER, "Movimientos de la cuenta en CSV", imported.orElse(null), d));
        return Stream.of(banks, tradeRepublic, myInvestor).flatMap(s -> s).toList();
    }

    private static Optional<LocalDate> latest(Stream<LocalDate> dates) { return dates.max(Comparator.naturalOrder()); }

    private static List<Account> accounts(Ledger ledger) {
        Map<String, BigDecimal> balances = ledger.lastBalanceByAccount();
        return ledger.lastDateByAccount().entrySet().stream()
                .map(e -> new Account(e.getKey(), e.getValue(), balances.get(e.getKey()))).toList();
    }

    private static List<ForecastRow> forecasts(YearComparison y) {
        return Stream.concat(y.main().stream().map(f -> ForecastRow.of(f, false)),
                y.actual().stream().map(f -> ForecastRow.of(f, true))).toList();
    }

    // ------------------------------------------------------------------ movimientos
    /** {@code index} y {@code key} identifican el movimiento al cambiarle la categoría. */
    record MovementRow(int index, String key, LocalDate date, String account, String description, BigDecimal amount, String category) {}

    /** Los más recientes que cumplen el filtro; {@code total} cuenta también los que no caben. */
    record MovementPage(int total, List<MovementRow> rows) {}

    static MovementPage movements(List<Movement> ledger, String text, boolean onlyUncategorized) {
        List<MovementRow> found = IntStream.range(0, ledger.size()).map(i -> ledger.size() - 1 - i)
                .filter(i -> (!onlyUncategorized || ledger.get(i).isUncategorized()) && matches(ledger.get(i), text))
                .mapToObj(i -> row(i, ledger.get(i))).toList();
        return new MovementPage(found.size(), found.stream().limit(MAX_MOVEMENTS).toList());
    }

    private static MovementRow row(int index, Movement m) {
        return new MovementRow(index, m.dedupKey(), m.date(), m.account(), m.description(), m.amount(), m.category());
    }

    private static boolean matches(Movement m, String text) {
        return String.join(" ", m.date().toString(), m.account(), m.description(), m.category(), m.amount().toPlainString())
                .toLowerCase(Locale.ROOT).contains(text.strip().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ importar
    /** {@code skipped}: anteriores a lo último registrado y ausentes del ledger. No se importan, pero hay que saberlo. */
    record ImportResult(boolean saved, List<FileResult> files, List<NewMovement> movements, List<Skipped> skipped,
                        List<NewOperation> operations, long uncategorized) {}

    /** {@code alreadyPresent} es null si no se sabe (los brókers). */
    record FileResult(String name, boolean supported, String source, int added, Integer alreadyPresent) {}

    record NewMovement(LocalDate date, String account, String description, BigDecimal amount, String category, String reason) {}

    record NewOperation(LocalDate date, String broker, String description, BigDecimal amount) {}

    record Skipped(LocalDate date, String account, String description, BigDecimal amount) {}

    static ImportResult imported(Ingestion.Result r, boolean saved) {
        List<FileResult> files = Fn.concat(
                r.banks().stream().map(b -> new FileResult(fileName(b.statement().source()), true, b.statement().account(),
                        b.added().size(), b.alreadyPresent())).toList(),
                r.newTr().stream().map(t -> new FileResult(fileName(t.source()), true, "Trade Republic", t.transactions().size(), null)).toList(),
                r.newMyInvestor().stream().map(m -> new FileResult(fileName(m.source()), true, MyInvestorParser.BROKER, m.movements().size(), null)).toList(),
                r.unsupported().stream().map(u -> new FileResult(fileName(u.source()), false, "", 0, null)).toList());
        return new ImportResult(saved, files,
                r.classified().stream().map(c -> new NewMovement(c.movement().date(), c.movement().account(),
                        c.movement().description(), c.movement().amount(), c.result().category(), c.result().source().label())).toList(),
                r.banks().stream().flatMap(b -> b.skipped().stream())
                        .map(m -> new Skipped(m.date(), m.account(), m.description(), m.amount())).toList(),
                Fn.concat(r.newTr().stream().flatMap(t -> t.transactions().stream())
                                .map(t -> new NewOperation(t.date(), "Trade Republic", t.type() + " " + t.name(), t.amount())).toList(),
                        r.newMyInvestor().stream().flatMap(m -> m.movements().stream()).map(Views::operation).toList()),
                r.uncategorizedCount());
    }

    private static NewOperation operation(BrokerMovement m) {
        return new NewOperation(m.date(), m.broker(), m.description().isBlank() ? "(sin concepto)" : m.description(), m.amount());
    }

    private static String fileName(Path p) { return p.getFileName().toString(); }

    // ------------------------------------------------------------------ foto de patrimonio
    record SnapshotForm(LocalDate today, List<Account> banks, List<BrokerForm> brokers, List<OtherAccount> others) {}

    /** {@code updatedUntil}: hasta cuándo llegan los movimientos con los que se ha calculado algo, o null si no hay. */
    record BrokerForm(String name, LocalDate lastDate, LocalDate updatedUntil, List<PositionRow> positions, List<NewOperation> unmatched) {}

    /** {@code value} es el de la última vez; {@code newValue} el que se propone para hoy, o null si hay que mirarlo. */
    record PositionRow(String instrument, String isin, String type, BigDecimal value, BigDecimal newValue, BigDecimal cost) {}

    /** Cuenta de fotos anteriores sin extractos ni posiciones: su valor solo puede ponerlo el usuario. */
    record OtherAccount(String name, BigDecimal lastValue) {}

    record SnapshotResult(LocalDate date, Map<String, BigDecimal> balances, BigDecimal total, ForecastRow forecast) {}

    static SnapshotForm snapshotForm(LocalDate today, Ledger ledger, List<Snapshot> snapshots, List<Position> positions,
                                     List<BrokerMovement> movements) {
        List<Account> banks = accounts(ledger).stream().filter(a -> a.balance() != null).toList();
        List<String> brokers = positions.stream().map(Position::broker).distinct().toList();
        List<String> known = Fn.concat(banks.stream().map(Account::name).toList(), brokers);
        return new SnapshotForm(today, banks, brokers.stream().map(b -> brokerForm(today, b, positions, movements)).toList(),
                Snapshot.accounts(snapshots).stream().filter(Predicate.not(known::contains))
                        .map(a -> new OtherAccount(a, snapshots.getLast().get(a))).toList());
    }

    private static BrokerForm brokerForm(LocalDate today, String broker, List<Position> positions, List<BrokerMovement> movements) {
        LocalDate last = positions.stream().filter(p -> p.broker().equals(broker)).map(Position::date)
                .max(Comparator.naturalOrder()).orElseThrow();
        List<Position> latest = Position.of(positions, broker, last);
        Optional<BrokerUpdate> update = BrokerUpdate.of(latest, movements);
        List<Position> updated = update.map(BrokerUpdate::positions).orElse(latest);
        return new BrokerForm(broker, last, update.map(BrokerUpdate::until).orElse(null),
                IntStream.range(0, latest.size()).mapToObj(i -> {
                    Position p = latest.get(i), u = updated.get(i);
                    // Un valor de otro día no se propone: guardarlo sin querer falsearía la foto de hoy.
                    boolean known = last.equals(today) || update.isPresent() && p.isCash();
                    return new PositionRow(p.instrument(), p.isin(), p.type(), p.value(), known ? u.value() : null, u.cost());
                }).toList(),
                update.stream().flatMap(u -> u.unmatched().stream()).map(Views::operation).toList());
    }
}
