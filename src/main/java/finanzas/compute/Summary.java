package finanzas.compute;

import finanzas.compute.Simulation.Column;
import finanzas.io.Num;
import finanzas.model.Records.ClosedYearLine;
import finanzas.model.Records.Snapshot;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

/** Resumen comparativo: ejercicios cerrados + año en curso (real y proyectado) + año siguiente. */
public final class Summary {

    private Summary() {}

    /** Fila: etiqueta + un valor por columna (null = "–"). pct=true → porcentaje; bold → fila de total. */
    public record Row(String label, List<BigDecimal> values, boolean pct, boolean bold) {}

    public record Section(String title, List<Row> rows) {}

    public record Result(List<String> columns, List<Section> sections, String note) {}

    /** Una columna del resumen: todo lo que se cuenta de un ejercicio (null = no aplica). */
    private record FiscalYear(String title, Function<String, BigDecimal> balance, BigDecimal netWorth,
                             BigDecimal income, BigDecimal savings, BigDecimal rate,
                             BigDecimal home, BigDecimal personal, BigDecimal incomeTax,
                             Optional<Column> simulation) {
        BigDecimal expenses() { return home.add(personal).add(incomeTax); }

        /** Dato que solo existe en los ejercicios simulados; en los cerrados, null. */
        BigDecimal simulated(Function<Column, BigDecimal> f) { return simulation.map(f).orElse(null); }
    }

    public static Result build(List<ClosedYearLine> closed, Simulation.Result sim) {
        Optional<Snapshot> current = Optional.ofNullable(sim.currentNetWorth());
        int year = sim.year();
        List<FiscalYear> years = Stream.concat(
                closed.stream().map(ClosedYearLine::year).filter(y -> y < year).distinct().sorted().map(y -> closedYear(closed, y)),
                Stream.of(
                        simulated(year + " (hoy)", sim.actual(), account -> current.map(h -> h.get(account)).orElse(null),
                                current.map(Snapshot::total).orElse(null)),
                        simulated(year + " (proy.)", sim.yearEnd(), account -> null, sim.yearEndNetWorth()),
                        simulated((year + 1) + " (proy.)", sim.nextYear(), account -> null, sim.nextYearEndNetWorth()))).toList();

        // Una fila por cuenta: las de la foto actual + las de los años cerrados.
        Stream<String> accounts = Stream.concat(
                current.stream().flatMap(h -> h.balances().keySet().stream()),
                closed.stream().filter(l -> l.section().equals("SALDO_FIN")).map(ClosedYearLine::item)).distinct();

        List<Section> sections = List.of(
                new Section("COMPOSICIÓN DEL PATRIMONIO (fin de año / hoy)", Stream.concat(
                        accounts.map(account -> row(years, account, e -> e.balance().apply(account))),
                        Stream.of(total(years, "PATRIMONIO TOTAL", FiscalYear::netWorth))).toList()),
                new Section("INGRESOS Y AHORRO", List.of(
                        row(years, "Ingresos netos", FiscalYear::income),
                        total(years, "Ahorro real / proyectado", FiscalYear::savings),
                        new Row("% Tasa de ahorro", values(years, FiscalYear::rate), true, false))),
                new Section("DESGLOSE DE GASTOS", List.of(
                        row(years, "Gasto casa / piso (hipoteca, comunidad, seguro, suministros)", FiscalYear::home),
                        row(years, "Gasto personal (fuera de casa + extraordinarios)", FiscalYear::personal),
                        row(years, "IRPF / obligaciones fiscales aparte", FiscalYear::incomeTax),
                        total(years, "TOTAL GASTOS", FiscalYear::expenses))),
                new Section("DESTINO DEL AHORRO (inversión vs colchón)", List.of(
                        row(years, "Ahorro total", e -> e.simulated(Column::totalSavings)),
                        row(years, "Aportado a inversión (plan)", e -> e.simulated(Column::invested)),
                        total(years, "Queda en colchón de efectivo", e -> e.simulated(Column::cashCushion)))));

        String note = year + " (hoy) = real de los " + sim.actualMonths() + " meses completos con datos. "
                + "Proyecciones lineales sin rentabilidad. Los años cerrados vienen de data/closed-years.csv.";
        return new Result(years.stream().map(FiscalYear::title).toList(), sections, note);
    }

    private static FiscalYear closedYear(List<ClosedYearLine> closed, int year) {
        List<ClosedYearLine> own = closed.stream().filter(l -> l.year() == year).toList();
        BigDecimal income = sum(own, "INGRESO"), netWorth = sum(own, "SALDO_FIN");
        BigDecimal savings = netWorth.subtract(sum(own, "SALDO_INICIO"));
        return new FiscalYear(String.valueOf(year), account -> endBalance(own, account), netWorth,
                income, savings, Num.ratio(savings, income),
                sum(own, "GASTO_CASA"), sum(own, "GASTO_FUERA"), sum(own, "IRPF"), Optional.empty());
    }

    private static FiscalYear simulated(String title, Column c, Function<String, BigDecimal> balance,
                                      BigDecimal netWorth) {
        return new FiscalYear(title, balance, netWorth, c.income(), c.totalSavings(), c.savingsRate(),
                c.propertyCosts().negate(), c.personalExpenses().negate(), BigDecimal.ZERO, Optional.of(c));
    }

    private static Row row(List<FiscalYear> years, String label, Function<FiscalYear, BigDecimal> f) {
        return new Row(label, values(years, f), false, false);
    }

    private static Row total(List<FiscalYear> years, String label, Function<FiscalYear, BigDecimal> f) {
        return new Row(label, values(years, f), false, true);
    }

    private static List<BigDecimal> values(List<FiscalYear> years, Function<FiscalYear, BigDecimal> f) {
        return years.stream().map(f).toList(); // toList() admite null
    }

    private static BigDecimal endBalance(List<ClosedYearLine> lines, String account) {
        return lines.stream().filter(l -> l.section().equals("SALDO_FIN") && l.item().equals(account))
                .map(ClosedYearLine::amount).findFirst().orElse(BigDecimal.ZERO);
    }

    private static BigDecimal sum(List<ClosedYearLine> lines, String section) {
        return Num.sum(lines.stream().filter(l -> l.section().equals(section)).map(ClosedYearLine::amount));
    }
}
