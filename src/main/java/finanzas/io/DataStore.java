package finanzas.io;

import finanzas.fn.Fn;
import finanzas.model.Movement;
import finanzas.model.Records.BrokerMovement;
import finanzas.model.Records.Category;
import finanzas.model.Records.ClosedYearLine;
import finanzas.model.Records.Forecast;
import finanzas.model.Records.Group;
import finanzas.model.Records.PlanItem;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;
import finanzas.model.Records.TrTransaction;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/** Lectura y escritura de la fuente de verdad: los CSV de data/. */
public record DataStore(Path dir) {

    private static final List<String> MOVEMENT_HEADER = List.of("fecha", "cuenta", "concepto", "importe", "saldo", "categoria");
    private static final List<String> POSITION_HEADER = List.of("fecha", "broker", "instrumento", "isin", "tipo", "valor", "coste");
    private static final List<String> BROKER_MOVEMENT_HEADER = List.of("fecha", "broker", "concepto", "importe");
    private static final List<String> TR_HEADER = List.of("fecha", "categoria", "tipo", "clase", "nombre", "isin", "titulos",
            "precio", "importe", "comision", "retencion", "descripcion");
    /** ingresos, gastos y tasa_ahorro se escriben para poder leer el CSV a simple vista, pero se calculan de los demás. */
    private static final List<String> FORECAST_HEADER = List.of("fecha", "anio", "escenario", "meses_reales", "nomina", "alquiler",
            "otros_ingresos", "gasto_recurrente", "gasto_extraordinario", "costes_piso", "ingresos", "gastos", "ahorro", "tasa_ahorro",
            "patrimonio_fecha", "patrimonio_fin_anio", "ahorro_siguiente", "patrimonio_fin_siguiente", "nota");

    // ---------- lectura ----------
    public List<Movement> movements() throws IOException {
        return read("movements.csv", m -> new Movement(date(m), m.get("cuenta"), m.get("concepto"),
                Num.parse(m.get("importe")), Num.parse(m.get("saldo")), m.get("categoria")));
    }

    public List<Category> categories() throws IOException {
        return read("categories.csv", m -> new Category(m.get("categoria"), Group.fromCode(m.get("grupo").trim())));
    }

    public List<Snapshot> snapshots() throws IOException {
        return read("snapshots.csv", m -> new Snapshot(date(m), balances(m))).stream()
                .sorted(Comparator.comparing(Snapshot::date)).toList();
    }

    public List<Position> positions() throws IOException {
        return read("positions.csv", m -> new Position(date(m), m.get("broker"), m.get("instrumento"), m.get("isin"),
                m.get("tipo"), Num.parseOrZero(m.get("valor")), Num.parse(m.get("coste"))));
    }

    public List<ClosedYearLine> closedYears() throws IOException {
        return read("closed-years.csv", m -> new ClosedYearLine(Integer.parseInt(m.get("anio").trim()), m.get("seccion"),
                m.get("concepto"), Num.parseOrZero(m.get("importe")), m.get("nota")));
    }

    public Map<String, String> assumptions() throws IOException {
        return read("assumptions.csv", m -> m).stream()
                .collect(Fn.toOrderedMap(m -> m.get("clave").trim(), m -> m.get("valor").trim()));
    }

    public List<PlanItem> plan() throws IOException {
        return read("investment-plan.csv", m -> new PlanItem(m.get("activo"), m.get("broker"), Num.parseOrZero(m.get("eur_mes"))));
    }

    public List<TrTransaction> trTransactions() throws IOException {
        return read("tr-transactions.csv", m -> new TrTransaction(date(m), m.get("categoria"), m.get("tipo"), m.get("clase"),
                m.get("nombre"), m.get("isin"), Num.parse(m.get("titulos")), Num.parse(m.get("precio")),
                Num.parse(m.get("importe")), Num.parse(m.get("comision")), Num.parse(m.get("retencion")),
                m.get("descripcion")));
    }

    public List<BrokerMovement> brokerMovements() throws IOException {
        return read("broker-movements.csv", m -> new BrokerMovement(date(m), m.get("broker"), m.get("concepto"), Num.parse(m.get("importe"))));
    }

    public List<Forecast> forecasts() throws IOException {
        return read("forecasts.csv", m -> new Forecast(date(m), Integer.parseInt(m.get("anio").trim()), m.get("escenario").trim(),
                Integer.parseInt(m.get("meses_reales").trim()), Num.parseOrZero(m.get("nomina")), Num.parseOrZero(m.get("alquiler")),
                Num.parseOrZero(m.get("otros_ingresos")), Num.parseOrZero(m.get("gasto_recurrente")),
                Num.parseOrZero(m.get("gasto_extraordinario")), Num.parseOrZero(m.get("costes_piso")), Num.parseOrZero(m.get("ahorro")),
                Num.parse(m.get("patrimonio_fecha")), Num.parse(m.get("patrimonio_fin_anio")), Num.parse(m.get("ahorro_siguiente")),
                Num.parse(m.get("patrimonio_fin_siguiente")), m.get("nota"))).stream()
                .sorted(Comparator.comparing(Forecast::date)).toList();
    }

    // ---------- escritura ----------
    public void saveMovements(List<Movement> movs) throws IOException {
        write("movements.csv", MOVEMENT_HEADER, movs, m -> Stream.of(m.date().toString(), m.account(), m.description(),
                Num.str(m.amount()), Num.str(m.balance()), m.category()));
    }

    public void saveSnapshots(List<Snapshot> snaps) throws IOException {
        List<String> accounts = Snapshot.accounts(snaps);
        write("snapshots.csv", Fn.concat(List.of("fecha"), accounts), snaps, s ->
                Stream.concat(Stream.of(s.date().toString()), accounts.stream().map(c -> Num.str(s.get(c)))));
    }

    public void savePositions(List<Position> positions) throws IOException {
        write("positions.csv", POSITION_HEADER, positions, p -> Stream.of(p.date().toString(), p.broker(), p.instrument(), p.isin(),
                p.type(), Num.str(p.value()), Num.str(p.cost())));
    }

    public void saveTrTransactions(List<TrTransaction> txs) throws IOException {
        write("tr-transactions.csv", TR_HEADER, txs, t -> Stream.of(t.date().toString(), t.category(), t.type(), t.assetClass(),
                t.name(), t.isin(), Num.str(t.shares()), Num.str(t.price()), Num.str(t.amount()), Num.str(t.fee()),
                Num.str(t.withholding()), t.description()));
    }

    public void saveBrokerMovements(List<BrokerMovement> movements) throws IOException {
        write("broker-movements.csv", BROKER_MOVEMENT_HEADER, movements, m ->
                Stream.of(m.date().toString(), m.broker(), m.description(), Num.str(m.amount())));
    }

    public void saveForecasts(List<Forecast> forecasts) throws IOException {
        write("forecasts.csv", FORECAST_HEADER, forecasts, f -> Stream.of(
                Stream.of(f.date().toString(), String.valueOf(f.year()), f.scenario(), String.valueOf(f.actualMonths())),
                Stream.of(f.salary(), f.rent(), f.otherIncome(), f.recurringExpenses(), f.extraordinaryExpenses(), f.propertyCosts(),
                        f.income(), f.expenses(), f.savings()).map(Num::money),
                Stream.of(f.savingsRate().setScale(4, RoundingMode.HALF_UP).toPlainString(), Num.money(f.netWorth()),
                        Num.money(f.yearEndNetWorth()), Num.money(f.nextYearSavings()), Num.money(f.nextYearEndNetWorth()), f.note()))
                .flatMap(s -> s));
    }

    // ---------- utilidades ----------
    private <T> List<T> read(String name, Function<Map<String, String>, T> row) throws IOException {
        Path p = dir.resolve(name);
        return Files.exists(p) ? Csv.readWithHeader(p).stream().map(row).toList() : List.of();
    }

    /** Los null se escriben como campo vacío ({@link Csv#escape}). */
    private <T> void write(String name, List<String> header, List<T> xs, Function<T, Stream<String>> row) throws IOException {
        Csv.write(dir.resolve(name), header, xs.stream().map(x -> row.apply(x).toList()).toList());
    }

    private static LocalDate date(Map<String, String> m) { return LocalDate.parse(m.get("fecha")); }

    private static Map<String, BigDecimal> balances(Map<String, String> m) {
        return m.entrySet().stream().filter(e -> !e.getKey().equals("fecha"))
                .collect(Fn.toOrderedMap(Map.Entry::getKey, e -> Num.parseOrZero(e.getValue())));
    }
}
