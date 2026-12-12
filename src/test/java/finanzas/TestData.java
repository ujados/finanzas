package finanzas;

import finanzas.model.Movement;
import finanzas.model.Records.Category;
import finanzas.model.Records.Group;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Utilidades para construir datos de prueba. */
public final class TestData {
    private TestData() {}

    public static BigDecimal bd(String v) { return new BigDecimal(v); }

    public static Movement mov(String date, String account, String description, String amount, String category) {
        return new Movement(LocalDate.parse(date), account, description, bd(amount), null, category);
    }

    public static Movement mov(String date, String account, String description, String amount, String balance, String category) {
        return new Movement(LocalDate.parse(date), account, description, bd(amount), bd(balance), category);
    }

    public static List<Category> categories() {
        return List.of(
                new Category("Ingreso - Nómina", Group.SALARY),
                new Category("Ingreso - Alquiler", Group.RENT),
                new Category("Ingreso - Intereses", Group.OTHER_INCOME),
                new Category("Movimiento interno", Group.INTERNAL),
                new Category("Vivienda - Hipoteca", Group.PROPERTY),
                new Category("Compras - Online", Group.EXTRAORDINARY),
                new Category("Alimentación - Restauración", Group.EXPENSE),
                new Category("Reembolso - Bizum amigos", Group.EXPENSE),
                new Category("Sin categoría", Group.EXPENSE));
    }

    /** Compara importes ignorando la escala (10 == 10.00). */
    public static void assertMoney(String expected, BigDecimal actual) {
        if (actual == null || bd(expected).compareTo(actual.setScale(2, java.math.RoundingMode.HALF_UP)) != 0) {
            throw new AssertionError("esperado " + expected + " pero fue " + actual);
        }
    }
}
