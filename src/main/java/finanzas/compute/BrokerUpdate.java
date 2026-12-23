package finanzas.compute;

import finanzas.io.Num;
import finanzas.model.Records.BrokerMovement;
import finanzas.model.Records.Position;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Las últimas posiciones de un bróker puestas al día con los movimientos de su cuenta: el efectivo y lo invertido en cada
 * fondo. Lo que vale cada fondo no se puede saber así, y se queda como estaba.
 *
 * @param until     fecha del último movimiento contado
 * @param positions las mismas posiciones, en el mismo orden, con el efectivo y los costes nuevos
 * @param unmatched movimientos que cuentan en el efectivo pero que no se sabe cómo afectan a lo invertido
 */
public record BrokerUpdate(LocalDate until, List<Position> positions, List<BrokerMovement> unmatched) {

    /** Vacío si no hay movimientos posteriores a las posiciones: entonces no se sabe nada nuevo. */
    public static Optional<BrokerUpdate> of(List<Position> latest, List<BrokerMovement> movements) {
        List<BrokerMovement> later = movements.stream().filter(m -> latest.stream()
                .anyMatch(p -> p.broker().equals(m.broker()) && m.date().isAfter(p.date()))).toList();
        return later.stream().map(BrokerMovement::date).max(Comparator.naturalOrder())
                .map(until -> new BrokerUpdate(until, latest.stream().map(p -> updated(p, latest, later)).toList(),
                        later.stream().filter(m -> isUnmatched(m, latest)).toList()));
    }

    private static Position updated(Position p, List<Position> all, List<BrokerMovement> later) {
        if (p.isCash()) return p.withValue(p.value().add(Num.sum(later, BrokerMovement::amount)));
        BigDecimal bought = Num.sum(later.stream().filter(BrokerUpdate::isOutflow)
                .filter(m -> target(m, all).equals(Optional.of(p))).map(BrokerMovement::amount)).negate();
        return p.cost() == null ? p : p.withCost(p.cost().add(bought));
    }

    /** Una salida que no es de ningún fondo conocido, o una venta: el coste de lo vendido no viene en el extracto. */
    private static boolean isUnmatched(BrokerMovement m, List<Position> all) { return isOutflow(m) == target(m, all).isEmpty(); }

    private static boolean isOutflow(BrokerMovement m) { return m.amount().signum() < 0; }

    /**
     * El fondo de un movimiento: su concepto es el principio del nombre ("FIDELITY MSCI WORLD INDEX P AC" viene cortado a
     * 30 letras). Si encajan varios, ninguno: mejor avisar que sumar donde no es.
     */
    private static Optional<Position> target(BrokerMovement m, List<Position> all) {
        String concept = normalized(m.description());
        List<Position> candidates = all.stream().filter(Predicate.not(Position::isCash))
                .filter(p -> !concept.isEmpty() && normalized(p.instrument()).startsWith(concept)).toList();
        return candidates.size() == 1 ? Optional.of(candidates.getFirst()) : Optional.empty();
    }

    private static String normalized(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }
}
