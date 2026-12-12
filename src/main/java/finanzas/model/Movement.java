package finanzas.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Un apunte bancario del ledger (Santander o imaginBank). */
public record Movement(LocalDate date, String account, String description, BigDecimal amount,
                       BigDecimal balance, String category) {

    public static final String UNCATEGORIZED = "Sin categoría";

    public boolean isUncategorized() { return UNCATEGORIZED.equals(category); }

    public Movement withCategory(String newCategory) {
        return new Movement(date, account, description, amount, balance, newCategory);
    }

    /** Clave para detectar duplicados al integrar exports solapados. */
    public String dedupKey() {
        return date + "|" + account + "|" + description.trim() + "|" + amount.stripTrailingZeros().toPlainString();
    }
}
