package finanzas.compute;

import finanzas.model.Records.BrokerMovement;
import finanzas.model.Records.Position;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static finanzas.TestData.assertMoney;
import static finanzas.TestData.bd;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrokerUpdateTest {

    private static Position position(String name, String type, String value, String cost) {
        return new Position(LocalDate.of(2026, 4, 6), "MyInvestor", name, "", type, bd(value), cost == null ? null : bd(cost));
    }

    private static BrokerMovement movement(String date, String description, String amount) {
        return new BrokerMovement(LocalDate.parse(date), "MyInvestor", description, bd(amount));
    }

    private static final List<Position> POSITIONS = List.of(
            position("Fondo Mundo Index P-ACC-EUR (hedged)", "INVERSION", "1050", "1000"),
            position("Fondo Emergentes (IE) Acc · Clase S", "INVERSION", "210", "200"),
            position("Efectivo", "EFECTIVO", "500", null));

    @Test
    void cashAndCostsFollowTheMovementsAfterTheSnapshot() {
        BrokerUpdate u = BrokerUpdate.of(POSITIONS, List.of(
                movement("2026-04-06", "FONDO MUNDO INDEX P AC", "-999"), // del día de la foto: ya estaba contado
                movement("2026-04-08", "FONDO MUNDO INDEX P AC", "-149.99"),
                movement("2026-04-09", "", "250"),
                movement("2026-04-15", "FONDO MUNDO INDEX P AC", "-150"),
                movement("2026-04-15", "FONDO EMERGENTES", "-100"),
                movement("2026-04-25", "PERIODO 24/03/2026 24/04/2026", "1.10"))).orElseThrow();
        assertEquals(LocalDate.of(2026, 4, 25), u.until());
        assertMoney("1299.99", u.positions().get(0).cost());
        assertMoney("1050", u.positions().get(0).value()); // lo que vale no se toca
        assertMoney("300", u.positions().get(1).cost());
        assertMoney("351.11", u.positions().get(2).value());
        assertNull(u.positions().get(2).cost());
        assertTrue(u.unmatched().isEmpty());
    }

    @Test
    void whatCannotBeAssignedIsReportedInsteadOfGuessed() {
        List<BrokerMovement> doubtful = List.of(
                movement("2026-04-10", "FONDO", "-10"),                   // encaja con los dos
                movement("2026-04-11", "FONDO NUEVO", "-20"),
                movement("2026-04-12", "FONDO MUNDO INDEX P AC", "300"),   // venta
                movement("2026-04-13", "", "-40"));
        BrokerUpdate u = BrokerUpdate.of(POSITIONS, doubtful).orElseThrow();
        assertEquals(doubtful, u.unmatched());
        assertMoney("1000", u.positions().get(0).cost());
        assertMoney("730", u.positions().get(2).value());
    }

    @Test
    void nothingToUpdateWithoutLaterMovementsOfThatBroker() {
        assertTrue(BrokerUpdate.of(POSITIONS, List.of(movement("2026-04-06", "", "250"),
                new BrokerMovement(LocalDate.of(2026, 5, 1), "Otro", "", bd("1")))).isEmpty());
    }
}
