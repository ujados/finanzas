package finanzas.ingest;

import finanzas.model.Movement;
import finanzas.xls.BiffReader;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static finanzas.TestData.assertMoney;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Parsers sobre rejillas como las que devuelve BiffReader (los exports reales son privados y no van al repo). */
class BankParsersTest {

    private static List<Object> row(Object... cells) { return new ArrayList<>(Arrays.asList(cells)); }

    @Test
    void santander() {
        List<List<Object>> g = List.of(
                row(null, null, "CUENTA SANTANDER", "FECHA"),
                row(null, null, "ES00...", "06/09/2026 | 15:11:34"),
                row(null, null, "Titular", "Saldo"),
                row(null, null, "NOMBRE", "2.500,10 EUR"),
                row(), row("Movimientos"), row(),
                row("FECHA OPERACIÓN", "FECHA VALOR", "CONCEPTO", "IMPORTE EUR", "SALDO"),
                row("07/09/2026", "05/09/2026", "Compra Bizum Amazon 05/03/2026", "-40.00", 2600.11),
                row("07/09/2026", "05/09/2026", "Compra X, Tarjeta 4111111111111111 ", -20.0, 2620.11));
        BankParsers.BankStatement bs = BankParsers.santander(g, Path.of("x.xls"));
        assertEquals(2, bs.movements().size());
        Movement m = bs.movements().get(0);
        assertEquals(LocalDate.of(2026, 9, 7), m.date());
        assertMoney("-40.00", m.amount());
        assertMoney("2600.11", m.balance());
        assertEquals("Compra X, Tarjeta ****1111", bs.movements().get(1).description());
        assertMoney("2500.10", bs.declaredBalance());
    }

    @Test
    void imaginWithSerialDatesAndDescriptionInTwoColumns() {
        List<List<Object>> g = List.of(
                row("Movimientos de la cuenta ES00..."),
                row("Importes expresados en euros"),
                row("Fecha", "Fecha valor", "Movimiento", "Más datos", "Importe", "Saldo"),
                row(46267.0, 46267.0, "Envio de dinero -", "Lucia Ejemplo Prueba", -600.0, 1500.40),
                row(46266.0, 46266.0, "PRES.00000000001", "", -450.00, 1100.30));
        BankParsers.BankStatement bs = BankParsers.imagin(g, Path.of("x.xls"));
        assertEquals(2, bs.movements().size());
        assertEquals(LocalDate.of(2026, 9, 2), bs.movements().get(0).date());
        assertEquals("Envio de dinero - | Lucia Ejemplo Prueba", bs.movements().get(0).description());
        assertEquals("PRES.00000000001", bs.movements().get(1).description());
        assertMoney("1500.40", bs.declaredBalance());
    }

    @Test
    void excelSerialDate() {
        assertEquals(LocalDate.of(2026, 9, 2), BiffReader.excelDate(46267));
        assertEquals(LocalDate.of(1900, 3, 1), BiffReader.excelDate(61));
    }

    @Test
    void unreadableAmountIsAnErrorNotALostRow() {
        List<List<Object>> g = List.of(
                row("FECHA OPERACIÓN", "FECHA VALOR", "CONCEPTO", "IMPORTE EUR", "SALDO"),
                row("07/09/2026", "05/09/2026", "Sin importe", "", 10.0),
                row("07/09/2026", "05/09/2026", "Rara", "1.234.567", 10.0));
        var e = assertThrows(IllegalArgumentException.class, () -> BankParsers.santander(g, Path.of("x.xls")));
        assertEquals("x.xls, fila 3: no entiendo el importe \"1.234.567\"", e.getMessage());
    }
}
