package finanzas.compute;

import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.model.Records.Category;
import finanzas.model.Records.Group;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Vista de consulta sobre el ledger + catálogo de categorías (el equivalente a los SUMIFS del Excel). */
public final class Ledger {

    private final List<Movement> movements;
    private final List<Category> categories;
    private final Map<String, Group> groupOf;

    public Ledger(List<Movement> movements, List<Category> categories) {
        this.movements = List.copyOf(movements);
        this.categories = List.copyOf(categories);
        this.groupOf = categories.stream().collect(Collectors.toUnmodifiableMap(Category::name, Category::group, (a, b) -> b));
    }

    public List<Movement> movements() { return movements; }

    public List<Category> categories() { return categories; }

    /** Grupo de una categoría; las desconocidas cuentan como GASTO (y salen en Validación). */
    public Group group(String category) {
        return groupOf.getOrDefault(category, Group.EXPENSE);
    }

    public boolean isKnown(String category) { return groupOf.containsKey(category); }

    /** Suma de importes con fecha en [desde, hasta) que cumplen el filtro. */
    public BigDecimal sum(LocalDate from, LocalDate to, Predicate<Movement> filter) {
        return Num.sum(movements.stream()
                .filter(m -> !m.date().isBefore(from) && m.date().isBefore(to))
                .filter(filter)
                .map(Movement::amount));
    }

    public BigDecimal sumGroup(LocalDate from, LocalDate to, Group g) {
        return sum(from, to, m -> group(m.category()) == g);
    }

    /** Última fecha registrada por cuenta. */
    public Map<String, LocalDate> lastDateByAccount() {
        return movements.stream().collect(Collectors.toMap(Movement::account, Movement::date,
                BinaryOperator.maxBy(Comparator.naturalOrder()), TreeMap::new));
    }

    /** Saldo del último movimiento de cada cuenta (según el propio export del banco). */
    public Map<String, BigDecimal> lastBalanceByAccount() {
        Map<String, LocalDate> last = lastDateByAccount();
        return movements.stream()
                .filter(m -> m.balance() != null && m.date().equals(last.get(m.account())))
                .collect(Collectors.toMap(Movement::account, Movement::balance, (a, b) -> b, TreeMap::new)); // último en orden de fichero
    }

    public List<Integer> years() {
        return movements.stream().map(m -> m.date().getYear()).distinct().sorted().toList();
    }
}
