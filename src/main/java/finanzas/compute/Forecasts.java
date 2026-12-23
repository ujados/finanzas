package finanzas.compute;

import finanzas.compute.Simulation.Column;
import finanzas.compute.Simulation.Period;
import finanzas.model.Records.Forecast;
import finanzas.model.Records.Snapshot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** Historial de previsiones de cierre: qué se preveía en cada fecha y en qué ha quedado. */
public final class Forecasts {
    private Forecasts() {}

    /**
     * Previsiones de un año, por fecha. {@code actual} es el resultado real, y solo está cuando los datos cubren el año entero.
     * Los escenarios alternativos van aparte: no se comparan, porque partían de otros supuestos.
     */
    public record YearComparison(int year, List<Forecast> main, List<Forecast> alternatives, Optional<Forecast> actual) {
        /** Con qué se comparan las demás: el resultado real o, mientras el año siga abierto, la última previsión. */
        public Optional<Forecast> reference() {
            return actual.or(() -> main.isEmpty() ? Optional.empty() : Optional.of(main.getLast()));
        }

        /** Las previsiones que tiene sentido comparar con la referencia (todas menos ella misma). */
        public List<Forecast> compared() {
            return main.stream().filter(f -> !reference().equals(Optional.of(f))).toList();
        }
    }

    /** La previsión de cierre de una simulación, tal y como se ve en {@code date}. */
    public static Forecast of(Simulation.Result sim, LocalDate date) {
        return forecast(date, sim.year(), sim.actualMonths(), sim.yearEnd(),
                Optional.ofNullable(sim.currentNetWorth()).map(Snapshot::total).orElse(null), sim.yearEndNetWorth(),
                sim.nextYear().totalSavings(), sim.nextYearEndNetWorth());
    }

    /** Añade la previsión, sustituyendo la que hubiera de ese mismo día, año y escenario. */
    public static List<Forecast> with(List<Forecast> previous, Forecast forecast) {
        Predicate<Forecast> same = f -> f.date().equals(forecast.date()) && f.year() == forecast.year()
                && f.scenario().equals(forecast.scenario());
        return Stream.concat(previous.stream().filter(same.negate()), Stream.of(forecast))
                .sorted(Comparator.comparing(Forecast::date)).toList();
    }

    /** Una comparación por año con previsiones, del más reciente al más antiguo. */
    public static List<YearComparison> compare(List<Forecast> forecasts, Ledger ledger, List<Snapshot> snapshots) {
        return forecasts.stream().map(Forecast::year).distinct().sorted(Comparator.reverseOrder())
                .map(year -> {
                    List<Forecast> ofYear = forecasts.stream().filter(f -> f.year() == year).toList();
                    return new YearComparison(year, ofYear.stream().filter(Forecast::isMain).toList(),
                            ofYear.stream().filter(Predicate.not(Forecast::isMain)).toList(), actual(year, ledger, snapshots));
                }).toList();
    }

    /** Resultado real de un año, si todas las cuentas tienen ya datos del siguiente. */
    private static Optional<Forecast> actual(int year, Ledger ledger, List<Snapshot> snapshots) {
        return ledger.lastDateByAccount().values().stream().min(Comparator.naturalOrder())
                .filter(cutoff -> cutoff.getYear() > year)
                .map(cutoff -> {
                    BigDecimal netWorth = yearEndNetWorth(year, snapshots);
                    return forecast(LocalDate.of(year, 12, 31), year, 12,
                            Simulation.actual(ledger, new Period(year, 12, cutoff), BigDecimal.ZERO), netWorth, netWorth, null, null);
                });
    }

    /** Patrimonio de la primera foto entre el 31 de diciembre y el 31 de enero; null si no hay ninguna. */
    private static BigDecimal yearEndNetWorth(int year, List<Snapshot> snapshots) {
        return snapshots.stream()
                .filter(s -> !s.date().isBefore(LocalDate.of(year, 12, 31)) && s.date().isBefore(LocalDate.of(year + 1, 2, 1)))
                .min(Comparator.comparing(Snapshot::date)).map(Snapshot::total).orElse(null);
    }

    private static Forecast forecast(LocalDate date, int year, int actualMonths, Column c, BigDecimal netWorth,
                                     BigDecimal yearEndNetWorth, BigDecimal nextYearSavings, BigDecimal nextYearEndNetWorth) {
        return new Forecast(date, year, Forecast.MAIN, actualMonths, cents(c.salary()), cents(c.rent()), cents(BigDecimal.ZERO),
                cents(c.recurringExpenses().negate()), cents(c.extraordinaryExpenses().negate()), cents(c.propertyCosts().negate()),
                cents(c.totalSavings()), cents(netWorth), cents(yearEndNetWorth), cents(nextYearSavings), cents(nextYearEndNetWorth), "");
    }

    private static BigDecimal cents(BigDecimal v) { return v == null ? null : v.setScale(2, RoundingMode.HALF_UP); }
}
