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
    void usageErrorsHaveClearMessages() throws Exception {
        assertEquals(new Output(1, "ERROR: Falta el valor de --root" + System.lineSeparator()), fz("status", "--root"));
        assertEquals(new Output(1, "ERROR: Falta el valor de --out" + System.lineSeparator()), fz("excel", "--out"));
        assertEquals(new Output(1, "ERROR: Opción desconocida: --dryrun" + System.lineSeparator()), fz("ingest", "x.xls", "--dryrun"));
        assertEquals(2, fz("nada").exitCode());
        Files.delete(root.resolve("data/movements.csv"));
        assertEquals(new Output(1, "ERROR: Ledger vacío" + System.lineSeparator()), fz("audit"));
    }
}
