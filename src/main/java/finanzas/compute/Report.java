package finanzas.compute;

import finanzas.io.DataStore;
import finanzas.model.Records.PlanItem;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;
import finanzas.model.Records.TrTransaction;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Todo lo calculado a partir de data/: lo que se persiste en computed/ y se pinta en el Excel. */
public record Report(Ledger ledger, Simulation.Result sim, Summary.Result summary, List<CategoryMatrix.Result> matrices,
                     Fiscal.Result fiscal, Validation.Result validation, List<Snapshot> snapshots,
                     List<Position> positions, List<TrTransaction> trTransactions,
                     List<Forecasts.YearComparison> forecasts) {

    public static Report build(DataStore store) throws IOException {
        Ledger ledger = new Ledger(store.movements(), store.categories());
        Map<String, String> assumptions = store.assumptions();
        List<Snapshot> snaps = store.snapshots();
        List<PlanItem> plan = store.plan();
        List<Position> positions = store.positions();
        List<TrTransaction> trs = store.trTransactions();

        Simulation.Result sim = Simulation.run(ledger, Simulation.detectPeriod(ledger, assumptions), assumptions, plan, snaps);
        Fiscal.Result fiscal = Fiscal.compute(trs);
        return new Report(ledger, sim, Summary.build(store.closedYears(), sim),
                ledger.years().stream().map(y -> CategoryMatrix.build(ledger, y)).toList(),
                fiscal, Validation.run(ledger, snaps, positions, fiscal.warnings()), snaps, positions, trs,
                Forecasts.compare(store.forecasts(), ledger, snaps));
    }

    public Optional<CategoryMatrix.Result> matrix(int year) {
        return matrices.stream().filter(m -> m.year() == year).findFirst();
    }

    public Optional<Snapshot> lastSnapshot() {
        return snapshots.isEmpty() ? Optional.empty() : Optional.of(snapshots.getLast());
    }

    /** Brókers con posiciones, en orden de aparición. */
    public List<String> brokers() {
        return positions.stream().map(Position::broker).distinct().toList();
    }

    /** Posiciones más recientes de un bróker. */
    public List<Position> latestPositions(String broker) {
        return positions.stream().filter(p -> p.broker().equals(broker)).map(Position::date).max(Comparator.naturalOrder())
                .map(date -> positionsAt(broker, date)).orElse(List.of());
    }

    /** Posiciones de un bróker en una fecha concreta. */
    public List<Position> positionsAt(String broker, LocalDate date) {
        return Position.of(positions, broker, date);
    }
}
