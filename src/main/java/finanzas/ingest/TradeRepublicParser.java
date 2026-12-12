package finanzas.ingest;

import finanzas.io.Csv;
import finanzas.io.Num;
import finanzas.model.Records.TrTransaction;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Export CSV nativo de Trade Republic (cabecera con "transaction_id", "asset_class"...). */
public final class TradeRepublicParser {

    private TradeRepublicParser() {}

    public static boolean looksLikeTrExport(Path file) throws IOException {
        if (!file.toString().toLowerCase(Locale.ROOT).endsWith(".csv")) return false;
        String header = Files.readString(file, StandardCharsets.UTF_8).lines().findFirst().orElse("");
        return header.contains("transaction_id") && header.contains("asset_class");
    }

    public static List<TrTransaction> parse(Path file) throws IOException {
        return Csv.readWithHeader(file).stream()
                .filter(m -> !m.getOrDefault("date", "").isBlank())
                .map(TradeRepublicParser::transaction)
                .toList();
    }

    private static TrTransaction transaction(Map<String, String> m) {
        return new TrTransaction(LocalDate.parse(m.get("date").substring(0, 10)), m.get("category"), m.get("type"),
                m.get("asset_class"), m.get("name"), m.get("symbol"), Num.parse(m.get("shares")),
                Num.parse(m.get("price")), Num.parse(m.get("amount")), Num.parse(m.get("fee")),
                Num.parse(m.get("tax")), m.get("description"));
    }

    /** Devuelve solo las operaciones que no estaban ya (por fecha+tipo+ISIN+importe+títulos, como multiconjunto). */
    public static List<TrTransaction> newOnes(List<TrTransaction> existing, List<TrTransaction> incoming) {
        return Dedup.newItems(existing, incoming, TrTransaction::dedupKey);
    }
}
