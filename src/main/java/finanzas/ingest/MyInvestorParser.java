package finanzas.ingest;

import finanzas.io.Csv;
import finanzas.io.Num;
import finanzas.model.Records.BrokerMovement;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Export CSV de los movimientos de la cuenta de MyInvestor (separado por punto y coma, sin saldo). */
public final class MyInvestorParser {

    public static final String BROKER = "MyInvestor";
    private static final String HEADER = "Fecha de operación;Fecha de valor;Concepto;Importe;Divisa";
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private MyInvestorParser() {}

    public static boolean looksLikeMyInvestorExport(Path file) throws IOException {
        return file.toString().toLowerCase(Locale.ROOT).endsWith(".csv")
                && new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().findFirst().orElse("").contains(HEADER);
    }

    public static List<BrokerMovement> parse(Path file) throws IOException {
        List<Map<String, String>> rows = Csv.readWithHeader(Files.readString(file, StandardCharsets.UTF_8), ';');
        // Sumar dólares como si fueran euros daría un efectivo falso.
        if (rows.stream().anyMatch(m -> !m.get("Divisa").strip().equals("EUR"))) {
            throw new IOException(file + ": tiene movimientos en otra divisa, y solo se admiten euros");
        }
        return rows.stream().map(m -> new BrokerMovement(LocalDate.parse(m.get("Fecha de operación").strip(), DMY), BROKER,
                m.get("Concepto").strip(), Num.parseLoose(m.get("Importe")))).toList();
    }

    /** Los que no estaban ya (ver {@link BrokerMovement#dedupKey}). */
    public static List<BrokerMovement> newOnes(List<BrokerMovement> existing, List<BrokerMovement> incoming) {
        return Dedup.newItems(existing, incoming, BrokerMovement::dedupKey);
    }
}
