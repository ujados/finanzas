package finanzas.ingest;

import finanzas.fn.Fn;
import finanzas.fn.Fn.Step;
import finanzas.ingest.BankParsers.BankStatement;
import finanzas.ingest.Categorizer.Classified;
import finanzas.ingest.LedgerMerger.Merged;
import finanzas.model.Movement;
import finanzas.model.Records.TrTransaction;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** Núcleo de {@code fz ingest}: de extractos leídos a "qué entra y cómo queda el ledger". No guarda ni imprime nada. */
public final class Ingestion {
    private Ingestion() {}

    /** Un fichero de entrada ya leído. */
    public sealed interface Statement permits BankStatement, TradeRepublic, Unsupported {}

    public record TradeRepublic(Path source, List<TrTransaction> transactions) implements Statement {}

    public record Unsupported(Path source) implements Statement {}

    /** Resultado: lo nuevo por fichero, los movimientos nuevos ya clasificados y el ledger y las operaciones completos. */
    public record Result(List<Unsupported> unsupported, List<TradeRepublic> newTr, List<Merged> banks,
                         List<Classified> classified, List<Movement> ledger, List<TrTransaction> transactions) {
        public int newTrCount() { return newTr.stream().mapToInt(t -> t.transactions().size()).sum(); }

        public long uncategorizedCount() {
            return classified.stream().map(Classified::categorized).filter(Movement::isUncategorized).count();
        }

        /** Saldo que declara cada banco, del extracto más reciente de la cuenta (el último en integrarse). */
        public Map<String, BigDecimal> declaredBalances() {
            return banks.stream().map(Merged::statement).filter(b -> b.declaredBalance() != null)
                    .collect(Fn.toOrderedMap(BankStatement::account, BankStatement::declaredBalance));
        }
    }

    public static Statement read(Path p) throws IOException {
        if (TradeRepublicParser.looksLikeTrExport(p)) return new TradeRepublic(p, TradeRepublicParser.parse(p));
        return p.toString().toLowerCase(Locale.ROOT).endsWith(".xls") ? BankParsers.parse(p) : new Unsupported(p);
    }

    public static Result integrate(List<Movement> ledger, List<TrTransaction> transactions, Categorizer categorizer,
                                  List<Statement> statements) {
        List<Merged> banks = LedgerMerger.mergeAll(ledger, ofType(statements, BankStatement.class).toList());
        List<Classified> classified = categorizer.classify(
                banks.stream().flatMap(b -> b.added().stream()).toList());

        List<TradeRepublic> newTr = Fn.mapWithState(ofType(statements, TradeRepublic.class).toList(), transactions, (accumulated, e) -> {
            List<TrTransaction> added = TradeRepublicParser.newOnes(accumulated, e.transactions());
            return new Step<>(Fn.concat(accumulated, added), new TradeRepublic(e.source(), added));
        });

        // sorted() es estable: respeta el orden dentro del día.
        return new Result(ofType(statements, Unsupported.class).toList(), newTr, banks, classified,
                Stream.concat(ledger.stream(), classified.stream().map(Classified::categorized))
                        .sorted(Comparator.comparing(Movement::date)).toList(),
                Stream.concat(transactions.stream(), newTr.stream().flatMap(t -> t.transactions().stream()))
                        .sorted(Comparator.comparing(TrTransaction::date)).toList());
    }

    private static <T extends Statement> Stream<T> ofType(List<Statement> statements, Class<T> type) {
        return statements.stream().filter(type::isInstance).map(type::cast);
    }
}
