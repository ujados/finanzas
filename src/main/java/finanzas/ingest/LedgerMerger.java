package finanzas.ingest;

import finanzas.fn.Fn;
import finanzas.fn.Fn.Step;
import finanzas.ingest.BankParsers.BankStatement;
import finanzas.io.Num;
import finanzas.model.Movement;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;

/**
 * Integra movimientos de un export en el ledger sin duplicar, por fecha de corte de cada cuenta:
 * <ul>
 *   <li>fecha &lt; último día ya registrado de esa cuenta → no entra; si además no está en el ledger, se avisa;</li>
 *   <li>fecha == último día → solo entra si no existe ya (comparando fecha+cuenta+concepto+importe, como multiconjunto);</li>
 *   <li>fecha &gt; último día → nuevo.</li>
 * </ul>
 * Así puedes descargar rangos solapados sin miedo.
 */
public final class LedgerMerger {

    private LedgerMerger() {}

    /**
     * Un extracto, los movimientos suyos que entran en el ledger y los {@code skipped}: anteriores a la fecha de corte
     * que no entran pero tampoco estaban.
     */
    public record Merged(BankStatement statement, List<Movement> added, List<Movement> skipped) {
        public int alreadyPresent() { return statement.movements().size() - added.size() - skipped.size(); }
    }

    /**
     * Integra varios extractos. Se procesan por su movimiento más antiguo, no en el orden recibido:
     * si entrara antes el más reciente, adelantaría la fecha de corte y se perdería el anterior.
     */
    public static List<Merged> mergeAll(List<Movement> ledger, List<BankStatement> statements) {
        List<BankStatement> oldestFirst = statements.stream()
                .sorted(Comparator.comparing(LedgerMerger::firstDay)).toList();
        return Fn.mapWithState(oldestFirst, ledger, (accumulated, statement) -> {
            List<Movement> added = newMovements(accumulated, statement.movements());
            return new Step<>(Fn.concat(accumulated, added), new Merged(statement, added, skipped(accumulated, statement.movements())));
        });
    }

    private static LocalDate firstDay(BankStatement b) {
        return b.movements().stream().map(Movement::date).min(Comparator.naturalOrder()).orElse(LocalDate.MAX);
    }

    public static List<Movement> newMovements(List<Movement> ledger, List<Movement> incoming) {
        Map<String, LocalDate> cutoff = cutoff(ledger);
        List<Movement> cutoffDay = ledger.stream().filter(m -> m.date().equals(cutoff.get(m.account()))).toList();

        // Los exports vienen del más reciente al más antiguo. Se les da la vuelta antes de deduplicar para que, entre
        // apuntes idénticos del día de corte, el nuevo sea el último (el que lleva el saldo bueno).
        List<Movement> candidates = incoming.reversed().stream()
                .filter(m -> !cutoff.containsKey(m.account()) || !m.date().isBefore(cutoff.get(m.account())))
                .toList();
        return Dedup.newItems(cutoffDay, candidates, Movement::dedupKey).stream()
                .sorted(Comparator.comparing(Movement::date)) // estable: conserva el orden dentro del día
                .toList();
    }

    /**
     * Anteriores al corte que no están en el ledger, en orden cronológico. Se comparan sin el concepto
     * (cuenta + fecha + importe) para no dar por perdido un apunte al que le has retocado el texto.
     */
    static List<Movement> skipped(List<Movement> ledger, List<Movement> incoming) {
        Map<String, LocalDate> cutoff = cutoff(ledger);
        List<Movement> previous = incoming.reversed().stream()
                .filter(m -> cutoff.containsKey(m.account()) && m.date().isBefore(cutoff.get(m.account())))
                .sorted(Comparator.comparing(Movement::date))
                .toList();
        return Dedup.newItems(ledger, previous, m -> m.account() + "|" + m.date() + "|" + Num.str(m.amount()));
    }

    /** Último día registrado de cada cuenta. */
    private static Map<String, LocalDate> cutoff(List<Movement> ledger) {
        return ledger.stream().collect(Collectors.toMap(
                Movement::account, Movement::date, BinaryOperator.maxBy(Comparator.naturalOrder())));
    }
}
