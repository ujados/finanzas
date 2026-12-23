package finanzas.compute;

import finanzas.compute.Validation.Check;
import finanzas.model.Movement;
import org.junit.jupiter.api.Test;

import java.util.List;

import static finanzas.TestData.categories;
import static finanzas.TestData.mov;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidationTest {

    private static Movement coffee(String date, String amount, String balance) {
        return mov(date, "Santander", "Cafetería", amount, balance, "Alimentación - Restauración");
    }

    private static Check balances(Movement... movements) {
        return Validation.run(new Ledger(List.of(movements), categories()), List.of(), List.of(), List.of()).checks().stream()
                .filter(c -> c.name().equals("Saldo día a día de Santander")).findFirst().orElseThrow();
    }

    /** Cobro, anulación y otro cobro igual: las dos filas idénticas son necesarias para que el saldo cuadre. */
    @Test
    void missingRepeatedChargeIsExplainedByItsAmount() {
        Movement start = coffee("2026-01-01", "-2", "100"), charge = coffee("2026-01-02", "-1", "99"),
                refund = coffee("2026-01-02", "1", "100"), next = coffee("2026-01-02", "-5", "94");
        assertEquals(Validation.Status.OK, balances(start, charge, refund, charge, next).status());

        Check c = balances(start, charge, refund, next);
        assertEquals("1 día(s) que no cuadran", c.value());
        assertTrue(c.detail().endsWith("2026-01-02: -1 €."), c.detail());
    }
}
