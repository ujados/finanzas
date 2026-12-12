package finanzas.compute;

import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.model.Records.Group;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Importe por categoría y mes para un año (el antiguo "Categorías 2026", ahora para cualquier año). */
public final class CategoryMatrix {

    private CategoryMatrix() {}

    /** Grupos que no son gasto: ingresos, movimientos internos y transferencias sin identificar. */
    public static final Set<Group> NON_EXPENSE =
            Set.of(Group.SALARY, Group.RENT, Group.OTHER_INCOME, Group.INTERNAL, Group.UNIDENTIFIED);

    /** {@code months}: 12 importes, de enero a diciembre. */
    public record Row(String category, Group group, List<BigDecimal> months) {
        public BigDecimal total() { return Num.sum(months.stream()); }

        /** Media de los meses con movimiento (como el COUNTIF("<>0") del Excel). */
        public BigDecimal monthlyAverage() {
            long n = months.stream().filter(m -> m.signum() != 0).count();
            return n == 0 ? BigDecimal.ZERO : total().divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
        }
    }

    public record Expense(String category, BigDecimal amount) {}

    public record Result(int year, List<Row> rows) {
        /** Suma por mes de todas las filas cuyo grupo no está excluido. */
        public List<BigDecimal> net(Set<Group> excluded) {
            List<Row> included = rows.stream().filter(r -> !excluded.contains(r.group())).toList();
            return IntStream.range(0, 12).mapToObj(i -> Num.sum(included, r -> r.months().get(i))).toList();
        }
    }

    public static Result build(Ledger ledger, int year) {
        Map<String, List<Movement>> byCategory = ledger.movements().stream()
                .filter(m -> m.date().getYear() == year)
                .collect(Collectors.groupingBy(Movement::category, LinkedHashMap::new, Collectors.toList()));
        return new Result(year, byCategory.entrySet().stream()
                .map(e -> new Row(e.getKey(), ledger.group(e.getKey()), byMonth(e.getValue())))
                .sorted(Comparator.comparing(CategoryMatrix::sortBlock).thenComparing(r -> r.total().abs().negate()))
                .toList());
    }

    private static List<BigDecimal> byMonth(List<Movement> movs) {
        return IntStream.rangeClosed(1, 12)
                .mapToObj(month -> Num.sum(movs.stream().filter(m -> m.date().getMonthValue() == month).map(Movement::amount)))
                .toList();
    }

    /** Ingresos arriba, después gastos; al final lo que no es ni ingreso ni gasto (internos y sin identificar). */
    private static int sortBlock(Row r) {
        if (r.group() == Group.INTERNAL || r.group() == Group.UNIDENTIFIED) return 2;
        return r.total().signum() >= 0 ? 0 : 1;
    }

    /** Top N gastos del año (excluye ingresos, internos y transferencias sin identificar) + "Otros". */
    public static List<Expense> topExpenses(Result r, int n) {
        List<Expense> expenses = r.rows().stream()
                .filter(row -> !NON_EXPENSE.contains(row.group()) && row.total().signum() < 0)
                .map(row -> new Expense(row.category(), row.total().negate()))
                .sorted(Comparator.comparing(Expense::amount).reversed())
                .toList();
        Expense others = new Expense("Otros (resto de gastos)", Num.sum(expenses.stream().skip(n).map(Expense::amount)));
        return Stream.concat(expenses.stream().limit(n), Stream.of(others).filter(g -> g.amount().signum() != 0)).toList();
    }
}
