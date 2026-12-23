package finanzas.compute;

import finanzas.io.Num;
import finanzas.model.Records.Group;
import finanzas.model.Records.PlanItem;
import finanzas.model.Records.Snapshot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Simulación del año en curso y el siguiente, en dos bloques:
 * TÚ (nómina − gasto personal) y PISO DE ALQUILER (alquiler − hipoteca/comunidad/seguro/suministros).
 * Base real = meses COMPLETOS del año cubiertos por el ledger; extrapolación lineal a cierre y año siguiente.
 * La inversión es "Movimiento interno" (no es gasto); proyección sin rentabilidad (conservadora).
 */
public final class Simulation {

    private Simulation() {}

    /** Una columna de la simulación (Real, Cierre año, Año siguiente). */
    public record Column(BigDecimal salary, BigDecimal recurringExpenses, BigDecimal extraordinaryExpenses,
                         BigDecimal rent, BigDecimal propertyCosts, BigDecimal invested) {
        public BigDecimal personalExpenses() { return recurringExpenses.add(extraordinaryExpenses); }
        public BigDecimal personalSavings() { return salary.add(personalExpenses()); }
        public BigDecimal propertyResult() { return rent.add(propertyCosts); }
        public BigDecimal income() { return salary.add(rent); }
        public BigDecimal totalSavings() { return personalSavings().add(propertyResult()); }
        public BigDecimal savingsRate() { return Num.ratio(totalSavings(), income()); }
        /** Ahorro que no se invierte: queda en efectivo. */
        public BigDecimal cashCushion() { return totalSavings().subtract(invested); }
    }

    public record Assumptions(BigDecimal monthlyRent, int remainingRentMonths, int nextYearRentMonths,
                              BigDecimal nextYearOneOffExpenses, int investingMonths) {}

    public record Result(int year, int actualMonths, LocalDate dataCutoff, Assumptions assumptions,
                         Column actual, Column yearEnd, Column nextYear,
                         BigDecimal averageSalary, BigDecimal averageRecurringExpenses, BigDecimal averagePropertyCosts,
                         Snapshot currentNetWorth, BigDecimal yearEndNetWorth, BigDecimal nextYearEndNetWorth,
                         BigDecimal monthlyInvestment, List<PlanItem> plan) {}

    /** Periodo analizado: año y meses completos, derivado de la fecha de corte de los bancos. */
    public record Period(int year, int actualMonths, LocalDate cutoff) {
        public LocalDate from() { return LocalDate.of(year, 1, 1); }
        public LocalDate to() { return from().plusMonths(actualMonths); }
    }

    /**
     * Corte = la cuenta bancaria más atrasada (min de las últimas fechas). Meses reales = meses completos
     * antes del mes del corte. Si el corte cae en enero, se analiza el año anterior completo.
     */
    public static Period detectPeriod(Ledger ledger, Map<String, String> assumptions) {
        LocalDate cutoff = ledger.lastDateByAccount().values().stream().min(Comparator.naturalOrder())
                .orElseThrow(() -> new IllegalStateException("Todavía no hay movimientos: importa primero algún extracto"));
        LocalDate lastFullMonth = cutoff.minusMonths(1);
        return new Period(intOr(assumptions, "anio", lastFullMonth.getYear()),
                intOr(assumptions, "meses_reales", lastFullMonth.getMonthValue()), cutoff);
    }

    public static Result run(Ledger ledger, Period p, Map<String, String> a, List<PlanItem> plan, List<Snapshot> snapshots) {
        Assumptions s = new Assumptions(
                Num.parseOrZero(a.get("alquiler_mensual")),
                intOr(a, "meses_alquiler_restantes", 12 - p.actualMonths()),
                intOr(a, "meses_alquiler_siguiente", 12),
                Num.parseOrZero(a.get("gastos_puntuales_siguiente")),
                intOr(a, "meses_invirtiendo", 12));

        BigDecimal months = BigDecimal.valueOf(p.actualMonths()), twelve = BigDecimal.valueOf(12);
        BigDecimal monthlyInvestment = Num.sum(plan, PlanItem::monthlyEur);
        Column actual = actual(ledger, p, monthlyInvestment);

        BigDecimal avgSalary = div(actual.salary(), months);
        BigDecimal avgRecurring = div(actual.recurringExpenses(), months);
        BigDecimal avgPropertyCosts = div(actual.propertyCosts(), months);

        Column yearEnd = new Column(avgSalary.multiply(twelve), avgRecurring.multiply(twelve), actual.extraordinaryExpenses(),
                actual.rent().add(s.monthlyRent().multiply(BigDecimal.valueOf(s.remainingRentMonths()))),
                avgPropertyCosts.multiply(twelve), monthlyInvestment.multiply(BigDecimal.valueOf(s.investingMonths())));
        Column next = new Column(avgSalary.multiply(twelve), avgRecurring.multiply(twelve), s.nextYearOneOffExpenses().negate(),
                s.monthlyRent().multiply(BigDecimal.valueOf(s.nextYearRentMonths())),
                avgPropertyCosts.multiply(twelve), monthlyInvestment.multiply(twelve));

        Snapshot current = snapshots.isEmpty() ? null : snapshots.getLast();
        BigDecimal base = current == null ? BigDecimal.ZERO : current.total();
        BigDecimal yearEndNetWorth = base.add(yearEnd.totalSavings().subtract(actual.totalSavings()));
        BigDecimal nextYearEndNetWorth = yearEndNetWorth.add(next.totalSavings());

        return new Result(p.year(), p.actualMonths(), p.cutoff(), s, actual, yearEnd, next, avgSalary, avgRecurring, avgPropertyCosts,
                current, yearEndNetWorth, nextYearEndNetWorth, monthlyInvestment, plan);
    }

    /** Lo que dice el ledger de los meses completos del periodo, sin proyectar nada. */
    static Column actual(Ledger ledger, Period p, BigDecimal monthlyInvestment) {
        LocalDate d = p.from(), h = p.to();
        return new Column(
                ledger.sumGroup(d, h, Group.SALARY),
                ledger.sumGroup(d, h, Group.EXPENSE),
                ledger.sumGroup(d, h, Group.EXTRAORDINARY),
                ledger.sumGroup(d, h, Group.RENT),
                ledger.sumGroup(d, h, Group.PROPERTY),
                monthlyInvestment.multiply(BigDecimal.valueOf(p.actualMonths())));
    }

    private static BigDecimal div(BigDecimal a, BigDecimal b) {
        return b.signum() == 0 ? BigDecimal.ZERO : a.divide(b, 10, RoundingMode.HALF_UP);
    }

    private static int intOr(Map<String, String> a, String k, int def) {
        String v = a.getOrDefault(k, "");
        return v.isBlank() ? def : Integer.parseInt(v.trim());
    }
}
