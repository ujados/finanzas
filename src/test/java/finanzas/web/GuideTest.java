package finanzas.web;

import finanzas.compute.Ledger;
import finanzas.model.Movement;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static finanzas.TestData.categories;
import static finanzas.TestData.mov;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuideTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 5);
    private static final Movement SANTANDER = mov("2027-01-04", "Santander", "Bar", "-1", "Alimentación - Restauración");

    private static Ledger ledger(Movement... movements) { return new Ledger(List.of(movements), categories()); }

    private static List<Boolean> done(Guide g) { return g.steps().stream().map(Guide.Step::done).toList(); }

    @Test
    void everythingDoneMeansNothingUntilNextMonth() {
        Guide g = Guide.of(TODAY, ledger(SANTANDER), Optional.of(LocalDate.of(2027, 1, 1)), true);
        assertEquals(List.of(true, true, true, true), done(g));
        assertEquals(LocalDate.of(2027, 2, 1), g.nextVisit());
    }

    @Test
    void newMonthStartsTheRoutineAgain() {
        Guide g = Guide.of(TODAY, ledger(SANTANDER, mov("2026-12-30", "imaginBank", "X", "-1", Movement.UNCATEGORIZED)),
                Optional.of(LocalDate.of(2026, 12, 31)), false);
        assertEquals(List.of(false, false, false, false), done(g));
        assertEquals("Sin movimientos de enero: imaginBank.", g.steps().get(0).status());
        assertEquals("Hay 1 movimiento sin categoría.", g.steps().get(1).status());
        assertTrue(g.steps().get(2).status().contains("se cierra 2026"), g.steps().get(2).status());
    }

    @Test
    void firstUseStartsByImporting() {
        Guide g = Guide.of(TODAY, ledger(), Optional.empty(), false);
        assertEquals("Todavía no hay ningún movimiento.", g.steps().getFirst().status());
        assertEquals(List.of(false, true, false, false), done(g));
    }
}
