package finanzas;

import finanzas.compute.Fiscal;
import finanzas.io.DataStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;

import static finanzas.TestData.assertMoney;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La CLI de extremo a extremo, sobre una copia de ejemplo/. */
class AppTest {

    private static final String TR_HEADER =
            "transaction_id,date,category,type,asset_class,name,symbol,shares,price,amount,fee,tax,description\n";

    @TempDir
    Path root;

    @BeforeEach
    void copyExample() throws IOException {
        Files.createDirectories(root.resolve("data"));
        try (var files = Files.list(Path.of("ejemplo/data"))) {
            for (Path f : files.toList()) Files.copy(f, root.resolve("data").resolve(f.getFileName()));
        }
    }

    private record Output(int exitCode, String text) {}

    private Output fz(String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int exitCode = App.run(List.of(args), Optional.of(root.toString()), new PrintStream(bytes, true, StandardCharsets.UTF_8));
        return new Output(exitCode, bytes.toString(StandardCharsets.UTF_8));
    }

    private DataStore store() { return new DataStore(root.resolve("data")); }

    private void appendLine(String file, String line) throws IOException {
        Files.writeString(root.resolve("data").resolve(file), line + "\n", StandardOpenOption.APPEND);
    }

    @Test
    void noCommandGeneratesComputedAndExcel() {
        assertEquals(0, fz().exitCode());
        assertTrue(Files.exists(root.resolve("computed/resumen.csv")));
        assertTrue(Files.exists(root.resolve("out/gastos_central.xlsx")));
    }

    @Test
    void ingestKeepsIdenticalTransactionsAndIsIdempotent() throws Exception {
        Path export = Files.writeString(root.resolve("tr.csv"), TR_HEADER
                + "a,2026-04-01T10:00:00Z,TRADING,BUY,FUND,ETF,XX1,1,50,-50,,,Plan\n"
                + "b,2026-04-01T10:05:00Z,TRADING,BUY,FUND,ETF,XX1,1,50,-50,,,Plan\n"
                + "c,2026-04-02T10:05:00Z,TRADING,SELL,FUND,ETF,XX1,-2,60,120,,,Venta\n");
        int before = store().trTransactions().size();

        assertEquals(0, fz("ingest", export.toString(), "--dry-run").exitCode());
        assertEquals(before, store().trTransactions().size());

        assertEquals(0, fz("ingest", export.toString()).exitCode());
        assertEquals(0, fz("ingest", export.toString()).exitCode());
        assertEquals(before + 3, store().trTransactions().size());

        Fiscal.Result fiscal = Fiscal.compute(store().trTransactions());
        assertTrue(fiscal.warnings().isEmpty());
        assertMoney("100", fiscal.sales().getLast().costBasis());
    }

    @Test
    void ingestKeepsMyInvestorMovementsApartAndIsIdempotent() throws Exception {
        String header = "Fecha de operación;Fecha de valor;Concepto;Importe;Divisa\r\n";
        Path export = Files.writeString(root.resolve("mi.csv"), header
                + "15/04/2026;16/04/2026;FONDO MUNDO;-1.149,99;EUR\r\n09/04/2026;09/04/2026;;250;EUR\r\n09/04/2026;09/04/2026;;250;EUR\r\n");
        int ledger = store().movements().size();
        assertEquals(0, fz("ingest", export.toString(), "--dry-run").exitCode());
        assertTrue(store().brokerMovements().isEmpty());

        assertEquals(0, fz("ingest", export.toString()).exitCode());
        // Otra descarga que repite días y en la que el banco ha añadido el concepto.
        Path next = Files.writeString(root.resolve("mi2.csv"), header + "16/04/2026;16/04/2026;;250;EUR\r\n"
                + "09/04/2026;09/04/2026;Persona Ficticia;250;EUR\r\n09/04/2026;09/04/2026;;250;EUR\r\n");
        assertTrue(fz("ingest", next.toString()).text().contains("MyInvestor: 1 movimientos nuevos"));
        assertEquals(4, store().brokerMovements().size());
        assertMoney("-1149.99", store().brokerMovements().get(2).amount());
        assertEquals(ledger, store().movements().size()); // no son gastos ni ingresos

        Path dollars = Files.writeString(root.resolve("usd.csv"), header + "17/04/2026;17/04/2026;;250;USD\r\n");
        assertTrue(fz("ingest", dollars.toString()).text().contains("otra divisa"));
    }

    @Test
    void statusShowsTaxWarnings() throws Exception {
        appendLine("tr-transactions.csv", "2026-03-20,TRADING,SELL,STOCK,Sin Compra,XX9,-1,10,1000,,,Ejemplo");
        Output s = fz("status");
        assertTrue(s.text().contains("[AVISO] Cálculo fiscal (FIFO): 1 aviso(s)"), s.text());
        assertTrue(s.text().contains("Venta sin títulos suficientes en el histórico: 2026-03-20 Sin Compra"), s.text());
    }

    @Test
    void snapshotReplacesTheOneFromThatDate() throws Exception {
        int before = store().snapshots().size();
        assertEquals(0, fz("snapshot", "2026-04-06", "Santander=1.234,56").exitCode());
        assertEquals(before, store().snapshots().size());
        assertMoney("1234.56", store().snapshots().getLast().get("Santander"));
        assertMoney("7600", store().snapshots().getLast().get("Trade Republic")); // suma de positions.csv

        Output withoutPositions = fz("snapshot", "2026-05-01");
        assertEquals(1, withoutPositions.exitCode());
        assertTrue(withoutPositions.text().contains("Sin valor para Trade Republic a 2026-05-01"), withoutPositions.text());
    }

    @Test
    void snapshotRecordsTheForecastOfThatDay() throws Exception {
        Files.deleteIfExists(root.resolve("data/forecasts.csv"));
        assertEquals(0, fz("snapshot", "2026-04-06").exitCode());
        assertEquals(0, fz("snapshot", "2026-04-06").exitCode());
        assertEquals(1, store().forecasts().size());
        assertMoney("28616.62", store().forecasts().getFirst().savings());
        assertMoney("45694.35", store().forecasts().getFirst().yearEndNetWorth());

        // Una foto atrasada no lleva previsión: saldría de los datos de ahora, no de los de entonces.
        Output late = fz("snapshot", "2026-01-31", "Trade Republic=4000");
        assertEquals(0, late.exitCode());
        assertTrue(late.text().contains("(sin previsión"), late.text());
        assertEquals(1, store().forecasts().size());
    }

    @Test
    void snapshotStillWorksWithoutMovements() throws Exception {
        Files.delete(root.resolve("data/movements.csv"));
        Files.deleteIfExists(root.resolve("data/forecasts.csv"));
        assertEquals(0, fz("snapshot", "2026-04-06", "Santander=1", "imaginBank=2").exitCode());
        assertTrue(store().forecasts().isEmpty());
    }

    @Test
    void usageErrorsHaveClearMessages() throws Exception {
        assertEquals(new Output(1, "ERROR: Falta el valor de --root" + System.lineSeparator()), fz("status", "--root"));
        assertEquals(new Output(1, "ERROR: Falta el valor de --out" + System.lineSeparator()), fz("excel", "--out"));
        assertEquals(new Output(1, "ERROR: Opción desconocida: --dryrun" + System.lineSeparator()), fz("ingest", "x.xls", "--dryrun"));
        assertEquals(2, fz("nada").exitCode());
        Files.delete(root.resolve("data/movements.csv"));
        assertEquals(new Output(1, "ERROR: Ledger vacío" + System.lineSeparator()), fz("audit"));
    }
}
