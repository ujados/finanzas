package finanzas.ingest;

import finanzas.fn.Fn;
import finanzas.fn.Fn.Step;
import finanzas.ingest.BankParsers.BankStatement;
import finanzas.ingest.Categorizer.Classified;
import finanzas.ingest.LedgerMerger.Merged;
import finanzas.model.Movement;
import finanzas.model.Records.BrokerMovement;
import finanzas.model.Records.TrTransaction;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/** Núcleo de {@code fz ingest}: de extractos leídos a "qué entra y cómo queda el ledger". No guarda ni imprime nada. */
public final class Ingestion {
    private Ingestion() {}

    /** Un fichero de entrada ya leído. */
    public sealed interface Statement permits BankStatement, TradeRepublic, MyInvestor, Unsupported {}

    public record TradeRepublic(Path source, List<TrTransaction> transactions) implements Statement {}

    public record MyInvestor(Path source, List<BrokerMovement> movements) implements Statement {}

    public record Unsupported(Path source) implements Statement {}

    /** Lo que ya hay guardado. */
    public record Existing(List<Movement> ledger, List<TrTransaction> transactions, List<BrokerMovement> brokerMovements) {}

    /** Resultado: lo nuevo por fichero, los movimientos nuevos ya clasificados y cómo queda todo lo guardado. */
    public record Result(List<Unsupported> unsupported, List<TradeRepublic> newTr, List<MyInvestor> newMyInvestor, List<Merged> banks,
                         List<Classified> classified, Existing updated) {
        public int newBrokerMovementCount() { return newMyInvestor.stream().mapToInt(m -> m.movements().size()).sum(); }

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
        if (MyInvestorParser.looksLikeMyInvestorExport(p)) return new MyInvestor(p, MyInvestorParser.parse(p));
        return p.toString().toLowerCase(Locale.ROOT).endsWith(".xls") ? BankParsers.parse(p) : new Unsupported(p);
    }

    public static Result integrate(Existing existing, Categorizer categorizer, List<Statement> statements) {
        List<Merged> banks = LedgerMerger.mergeAll(existing.ledger(), ofType(statements, BankStatement.class).toList());
        List<Classified> classified = categorizer.classify(
                banks.stream().flatMap(b -> b.added().stream()).toList());

        List<TradeRepublic> newTr = Fn.mapWithState(ofType(statements, TradeRepublic.class).toList(), existing.transactions(), (accumulated, e) -> {
            List<TrTransaction> added = TradeRepublicParser.newOnes(accumulated, e.transactions());
            return new Step<>(Fn.concat(accumulated, added), new TradeRepublic(e.source(), added));
        });

        List<MyInvestor> newMyInvestor = Fn.mapWithState(ofType(statements, MyInvestor.class).toList(), existing.brokerMovements(), (accumulated, e) -> {
            List<BrokerMovement> added = MyInvestorParser.newOnes(accumulated, e.movements());
            return new Step<>(Fn.concat(accumulated, added), new MyInvestor(e.source(), added));
        });

        return new Result(ofType(statements, Unsupported.class).toList(), newTr, newMyInvestor, banks, classified, new Existing(
                byDate(existing.ledger(), classified.stream().map(Classified::categorized), Movement::date),
                byDate(existing.transactions(), newTr.stream().flatMap(t -> t.transactions().stream()), TrTransaction::date),
                byDate(existing.brokerMovements(), newMyInvestor.stream().flatMap(m -> m.movements().stream()), BrokerMovement::date)));
    }

    /** sorted() es estable: respeta el orden dentro del día. */
    private static <T> List<T> byDate(List<T> existing, Stream<T> added, Function<T, LocalDate> date) {
        return Stream.concat(existing.stream(), added).sorted(Comparator.comparing(date)).toList();
    }

    private static <T extends Statement> Stream<T> ofType(List<Statement> statements, Class<T> type) {
        return statements.stream().filter(type::isInstance).map(type::cast);
    }
}
