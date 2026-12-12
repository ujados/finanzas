package finanzas.compute;

import finanzas.fn.Fn;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Construye fotos de patrimonio a partir del ledger y las posiciones. */
public final class Snapshots {
    private Snapshots() {}

    /**
     * Foto de una fecha. Cuentas = las de las fotos previas + las del ledger + brókers + las forzadas a mano.
     * Valor de cada una: el forzado; si no, la suma de posiciones de esa fecha; si no, el saldo del último movimiento.
     */
    public static Snapshot build(LocalDate date, Map<String, BigDecimal> forced, List<Snapshot> previous,
                                 Map<String, BigDecimal> ledgerBalances, List<Position> positions) {
        Map<String, Optional<BigDecimal>> values = Stream.of(Snapshot.accounts(previous), ledgerBalances.keySet(),
                        positions.stream().map(Position::broker).toList(), forced.keySet())
                .flatMap(Collection::stream).distinct()
                .collect(Fn.toOrderedMap(c -> c, c -> Optional.ofNullable(forced.get(c))
                        .or(() -> positionsSum(positions, c, date))
                        .or(() -> Optional.ofNullable(ledgerBalances.get(c)))));
        String missing = values.entrySet().stream().filter(e -> e.getValue().isEmpty()).map(Map.Entry::getKey)
                .collect(Collectors.joining(", "));
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Sin valor para " + missing + " a " + date
                    + ": añade posiciones con esa fecha en data/positions.csv o pásalo como \"Cuenta=valor\".");
        }
        return new Snapshot(date, values.entrySet().stream()
                .collect(Fn.toOrderedMap(Map.Entry::getKey, e -> e.getValue().orElseThrow())));
    }

    /** Añade la foto, sustituyendo la que hubiera de esa misma fecha. */
    public static List<Snapshot> with(List<Snapshot> previous, Snapshot snapshot) {
        return Stream.concat(previous.stream().filter(s -> !s.date().equals(snapshot.date())), Stream.of(snapshot))
                .sorted(Comparator.comparing(Snapshot::date)).toList();
    }

    private static Optional<BigDecimal> positionsSum(List<Position> positions, String broker, LocalDate date) {
        return Position.of(positions, broker, date).stream().map(Position::value).reduce(BigDecimal::add);
    }
}
