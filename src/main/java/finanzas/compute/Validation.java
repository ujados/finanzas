package finanzas.compute;

import finanzas.fn.Fn;
import finanzas.fn.Fn.Step;
import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Chivatos de salud del ledger y de la coherencia entre ficheros. */
public final class Validation {

    private Validation() {}

    public enum Status {
        OK("OK"), WARNING("AVISO");

        private final String code;

        Status(String code) { this.code = code; }

        /** Texto del estado en validacion.csv y en el Excel. */
        public String code() { return code; }
    }

    public record Check(String name, String value, Status status, String detail) {
        static Check info(String name, String value, String detail) { return of(name, value, true, detail); }

        static Check of(String name, String value, boolean ok, String detail) {
            return new Check(name, value, ok ? Status.OK : Status.WARNING, detail);
        }
    }

    public record CategoryCount(String category, String group, int n, BigDecimal total, boolean official) {}

    public record Result(List<Check> checks, List<CategoryCount> byCategory, List<Movement> uncategorized) {
        public long warningCount() { return checks.stream().filter(c -> c.status() == Status.WARNING).count(); }
    }

    private static final BigDecimal SNAPSHOT_TOLERANCE = new BigDecimal("0.05");
    private static final int MAX_GAPS = 8;

    public static Result run(Ledger ledger, List<Snapshot> snapshots, List<Position> positions, List<String> taxWarnings) {
        List<Movement> movs = ledger.movements();
        List<Movement> uncategorized = movs.stream().filter(Movement::isUncategorized).toList();
        Map<String, List<Movement>> byCategory = movs.stream()
                .collect(Collectors.groupingBy(Movement::category, TreeMap::new, Collectors.toList()));
        List<String> orphans = byCategory.keySet().stream().filter(c -> !c.isBlank() && !ledger.isKnown(c)).toList();

        List<Check> checks = Stream.of(
                labelling(movs, uncategorized, orphans),
                cutoffs(ledger),
                chainedBalances(movs),
                snapshotVsPositions(snapshots, positions),
                fiscal(taxWarnings)).flatMap(s -> s).toList();

        List<CategoryCount> counts = Stream.concat(
                ledger.categories().stream().map(c -> counts(c.name(), c.group().code(), byCategory, true)),
                orphans.stream().map(h -> counts(h, "?", byCategory, false))).toList();
        return new Result(checks, counts, uncategorized);
    }

    private static CategoryCount counts(String category, String group, Map<String, List<Movement>> byCategory, boolean official) {
        List<Movement> own = byCategory.getOrDefault(category, List.of());
        return new CategoryCount(category, group, own.size(), Num.sum(own, Movement::amount), official);
    }

    private static Stream<Check> labelling(List<Movement> movs, List<Movement> uncategorized, List<String> orphans) {
        long blank = movs.stream().filter(m -> m.category().isBlank()).count();
        return Stream.of(
                Check.info("Movimientos en el ledger", String.valueOf(movs.size()), ""),
                Check.of("Sin etiquetar (categoría vacía)", String.valueOf(blank), blank == 0, ""),
                Check.of("En 'Sin categoría'", uncategorized.size() + " mov. / " + euros(Num.sum(uncategorized, Movement::amount)), uncategorized.isEmpty(),
                        "Revísalos en la hoja Movimientos (filtro por categoría)."),
                Check.of("Categorías fuera del catálogo (huérfanas)", String.valueOf(orphans.size()), orphans.isEmpty(),
                        String.join(", ", orphans)));
    }

    /** Fecha de corte y último saldo por cuenta. */
    private static Stream<Check> cutoffs(Ledger ledger) {
        Map<String, BigDecimal> balances = ledger.lastBalanceByAccount();
        return ledger.lastDateByAccount().entrySet().stream().map(e -> Check.info(
                "Datos de " + e.getKey() + " hasta", e.getValue().toString(), "Saldo del último movimiento: "
                        + Optional.ofNullable(balances.get(e.getKey())).map(Validation::euros).orElse("—")));
    }

    /**
     * Saldo encadenado por días: saldo de cierre del día anterior + suma del día debe coincidir con algún saldo
     * de ese día (el de cierre). Robusto al orden de los apuntes dentro del día.
     */
    private static Stream<Check> chainedBalances(List<Movement> movs) {
        Map<String, Map<LocalDate, List<Movement>>> byAccountAndDay = movs.stream().filter(m -> m.balance() != null)
                .collect(Collectors.groupingBy(Movement::account, TreeMap::new,
                        Collectors.groupingBy(Movement::date, TreeMap::new, Collectors.toList())));
        return byAccountAndDay.entrySet().stream().map(e -> {
            List<Gap> gaps = gaps(List.copyOf(e.getValue().values()));
            return Check.of("Saldo día a día de " + e.getKey(), gaps.isEmpty() ? "cuadra" : gaps.size() + " día(s) que no cuadran",
                    gaps.isEmpty(), gapsDetail(gaps));
        });
    }

    /** Día cuyo saldo no encadena con el cierre del anterior, y por cuánto: negativo si falta un gasto (o sobra un ingreso). */
    private record Gap(LocalDate date, BigDecimal difference) {}

    private static List<Gap> gaps(List<List<Movement>> days) {
        return Fn.mapWithState(days, Optional.<BigDecimal>empty(), (previousClose, day) -> {
            Optional<BigDecimal> expected = previousClose.map(c -> c.add(Num.sum(day, Movement::amount)));
            BigDecimal close = expected.filter(x -> day.stream().anyMatch(m -> m.balance().compareTo(x) == 0))
                    .orElseGet(() -> likelyClose(day));
            return new Step<>(Optional.of(close), expected.map(close::subtract).filter(d -> d.signum() != 0)
                    .map(d -> new Gap(day.getFirst().date(), d)));
        }).stream().flatMap(Optional::stream).toList();
    }

    private static String gapsDetail(List<Gap> gaps) {
        return gaps.isEmpty() ? "" : "Los movimientos guardados no explican el saldo que da el banco: falta alguno (o sobra) por esta diferencia. "
                + gaps.stream().limit(MAX_GAPS).map(g -> g.date() + ": " + euros(g.difference())).collect(Collectors.joining("; "))
                + (gaps.size() > MAX_GAPS ? " …" : ".");
    }

    /** Sin referencia previa: el saldo de cierre es el que no es "punto de partida" de otro apunte del día. */
    private static BigDecimal likelyClose(List<Movement> day) {
        return day.stream()
                .filter(m -> day.stream().noneMatch(o -> o != m && m.balance().add(o.amount()).compareTo(o.balance()) == 0))
                .findFirst().orElse(day.getLast()).balance();
    }

    /** Foto de patrimonio frente a las posiciones más recientes (del mismo día). */
    private static Stream<Check> snapshotVsPositions(List<Snapshot> snapshots, List<Position> positions) {
        if (snapshots.isEmpty() || positions.isEmpty()) return Stream.empty();
        LocalDate date = positions.stream().map(Position::date).max(Comparator.naturalOrder()).orElseThrow();
        Optional<Snapshot> snapshot = snapshots.stream().filter(s -> s.date().equals(date)).findFirst();
        return positions.stream().filter(p -> p.date().equals(date)).map(Position::broker).distinct().map(broker -> {
            BigDecimal sum = Num.sum(Position.of(positions, broker, date), Position::value);
            String which = broker + " (" + date + ")";
            return snapshot.map(f -> {
                BigDecimal balance = f.get(broker);
                boolean ok = balance.subtract(sum).abs().compareTo(SNAPSHOT_TOLERANCE) <= 0;
                return Check.of("Foto vs posiciones " + which, balance.toPlainString() + " vs " + euros(sum), ok,
                        ok ? "" : "La foto de patrimonio no cuadra con la suma de positions.csv.");
            }).orElseGet(() -> Check.of("Posiciones " + which, euros(sum), false,
                    "No hay foto de patrimonio con esa fecha en snapshots.csv."));
        });
    }

    /** Solo aparece si el cálculo FIFO ha tenido que avisar de algo: entonces las ganancias no son fiables. */
    private static Stream<Check> fiscal(List<String> warnings) {
        return warnings.isEmpty() ? Stream.empty()
                : Stream.of(Check.of("Cálculo fiscal (FIFO)", warnings.size() + " aviso(s)", false, String.join("; ", warnings)));
    }

    private static String euros(BigDecimal v) { return v.toPlainString() + " €"; }
}
