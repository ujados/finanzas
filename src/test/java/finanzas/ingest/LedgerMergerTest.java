package finanzas.ingest;

import finanzas.ingest.BankParsers.BankStatement;
import finanzas.model.Movement;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static finanzas.TestData.assertMoney;
import static finanzas.TestData.mov;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LedgerMergerTest {

    private final List<Movement> ledger = List.of(
            mov("2026-07-29", "Santander", "Cena", "-20", "Alimentación - Restauración"),
            mov("2026-07-30", "Santander", "Bizum De Amiga", "4.9", "Reembolso - Bizum amigos"),
            mov("2026-07-30", "Santander", "Uber", "-25.1", "Transporte - Taxi/VTC"),
            mov("2026-08-01", "imaginBank", "PRES.1", "-450.00", "Vivienda - Hipoteca"));

    @Test
    void ignoresEntriesBeforeTheCutoffAndAddsLaterOnes() {
        // Export solapado: trae lo ya registrado + lo nuevo (del más reciente al más antiguo, como los bancos)
        List<Movement> export = List.of(
                mov("2026-08-03", "Santander", "Bar La Esquina", "-30.5", null),
                mov("2026-07-30", "Santander", "Bizum De Amiga", "4.9", null),
                mov("2026-07-30", "Santander", "Uber", "-25.1", null),
                mov("2026-07-29", "Santander", "Cena", "-20", null));
        LedgerMerger.Merged r = LedgerMerger.mergeAll(ledger, List.of(statement(export))).getFirst();
        assertEquals(1, r.added().size());
        assertEquals("Bar La Esquina", r.added().get(0).description());
        assertEquals(3, r.alreadyPresent());
    }

    @Test
    void cutoffDayIsComparedAsAMultiset() {
        // El día de corte hubo un Uber; el export trae dos Uber iguales ese día → uno es nuevo
        List<Movement> export = List.of(
                mov("2026-07-30", "Santander", "Uber", "-25.10", null),
                mov("2026-07-30", "Santander", "Uber", "-25.1", null));
        LedgerMerger.Merged r = LedgerMerger.mergeAll(ledger, List.of(statement(export))).getFirst();
        assertEquals(1, r.added().size());
        assertEquals(1, r.alreadyPresent());
    }

    @Test
    void newAccountIsFullyImported() {
        List<Movement> export = List.of(mov("2020-01-01", "OtroBanco", "X", "1", null));
        assertEquals(1, LedgerMerger.newMovements(ledger, export).size());
    }

    @Test
    void ascendingChronologicalOrder() {
        List<Movement> export = List.of(
                mov("2026-08-05", "Santander", "B", "-2", null),
                mov("2026-08-04", "Santander", "A", "-1", null));
        List<Movement> n = LedgerMerger.newMovements(ledger, export);
        assertEquals("A", n.get(0).description());
        assertEquals("B", n.get(1).description());
    }

    @Test
    void masksCardNumbers() {
        assertEquals("Compra X, Tarjeta ****1111 , Comision 0,00", BankParsers.maskCards("Compra X, Tarjeta 4111111111111111 , Comision 0,00"));
        assertEquals("Compra Paypal *uber Bv, 1234567890", BankParsers.maskCards("Compra Paypal *uber Bv, 1234567890"));
    }

    @Test
    void severalStatementsOfOneAccountAreImportedEvenIfTheLatestComesFirst() {
        BankStatement august = statement(List.of(mov("2026-08-20", "Santander", "Agosto", "-1", null)));
        BankStatement september = statement(List.of(mov("2026-09-10", "Santander", "Septiembre", "-2", null),
                mov("2026-08-20", "Santander", "Agosto", "-1", null))); // solapa con el otro
        List<String> added = LedgerMerger.mergeAll(ledger, List.of(september, august)).stream()
                .flatMap(m -> m.added().stream()).map(Movement::description).toList();
        assertEquals(List.of("Agosto", "Septiembre"), added);
    }

    @Test
    void amongIdenticalCutoffDayEntriesTheNewOneIsTheLast() {
        List<Movement> alreadyRecorded = List.of(mov("2026-07-30", "Santander", "Uber", "-25", "100", "Transporte - Taxi/VTC"));
        List<Movement> export = List.of(
                mov("2026-07-30", "Santander", "Uber", "-25", "75", null),
                mov("2026-07-30", "Santander", "Uber", "-25", "100", null));
        List<Movement> added = LedgerMerger.newMovements(alreadyRecorded, export);
        assertEquals(1, added.size());
        assertMoney("75", added.getFirst().balance());
    }

    @Test
    void reportsEntriesBeforeTheCutoffMissingFromTheLedger() {
        LedgerMerger.Merged r = LedgerMerger.mergeAll(ledger, List.of(statement(List.of(
                mov("2026-08-03", "Santander", "Nuevo", "-1", null),
                mov("2026-07-29", "Santander", "Cena", "-20.00", null),            // la segunda igual: en el ledger solo hay una
                mov("2026-07-29", "Santander", "Cena con otro texto", "-20", null),
                mov("2026-07-01", "Santander", "Perdido", "-7", null))))).getFirst();
        assertEquals(List.of("Nuevo"), r.added().stream().map(Movement::description).toList());
        assertEquals(List.of("Perdido", "Cena"), r.skipped().stream().map(Movement::description).toList());
        assertEquals(1, r.alreadyPresent());
    }

    @Test
    void newAccountSkipsNothing() {
        BankStatement other = new BankStatement("OtroBanco", List.of(mov("2020-01-01", "OtroBanco", "X", "1", null)), null, Path.of("x.xls"));
        assertEquals(List.of(), LedgerMerger.mergeAll(ledger, List.of(other)).getFirst().skipped());
    }

    private static BankStatement statement(List<Movement> movs) {
        return new BankStatement("Santander", movs, null, Path.of("x.xls"));
    }
}
