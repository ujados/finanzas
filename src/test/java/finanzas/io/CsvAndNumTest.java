package finanzas.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CsvAndNumTest {

    @Test
    void roundTripWithQuotesCommasAndNewlines() throws Exception {
        Path f = Files.createTempDirectory("csv").resolve("t.csv");
        List<List<String>> rows = List.of(
                List.of("2026-09-07", "Compra Paypal *uber Bv, 1234567890", "-4.99"),
                List.of("2026-09-08", "Dice \"hola\"", "10"),
                List.of("2026-09-09", "línea1\nlínea2", ""));
        Csv.write(f, List.of("fecha", "concepto", "importe"), rows);
        List<Map<String, String>> back = Csv.readWithHeader(f);
        assertEquals(3, back.size());
        assertEquals("Compra Paypal *uber Bv, 1234567890", back.get(0).get("concepto"));
        assertEquals("Dice \"hola\"", back.get(1).get("concepto"));
        assertEquals("línea1\nlínea2", back.get(2).get("concepto"));
        assertEquals("", back.get(2).get("importe"));
    }

    @Test
    void semicolonSeparatorAndBom() {
        List<Map<String, String>> r = Csv.readWithHeader("﻿Fecha;Importe\r\n03/09/2026;-99,93\r\n", ';');
        assertEquals("-99,93", r.get(0).get("Importe"));
        assertEquals("03/09/2026", r.get(0).get("Fecha"));
    }

    @Test
    void numbersInBankFormat() {
        assertEquals(0, new BigDecimal("2500.10").compareTo(Num.parseLoose("2.500,10 EUR")));
        assertEquals(0, new BigDecimal("-40.00").compareTo(Num.parseLoose("-40.00")));
        assertEquals(0, new BigDecimal("-99.93").compareTo(Num.parseLoose("-99,93")));
        assertNull(Num.parseLoose("  "));
    }

    @Test
    void repoFormatHasNoTrailingZeros() {
        assertEquals("10", Num.str(new BigDecimal("10.00")));
        assertEquals("-4.99", Num.str(new BigDecimal("-4.990")));
        assertEquals("1000", Num.str(new BigDecimal("1E+3")));
        assertEquals("12.35", Num.money(new BigDecimal("12.345")));
    }

    @Test
    void writeReplacesTheFileAndLeavesNoTempFiles(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("sub/t.csv");
        Csv.write(f, List.of("a"), List.of(List.of("1"), List.of("2")));
        Csv.write(f, List.of("a"), List.of(List.of("3")));
        assertEquals("a\n3\n", Files.readString(f));
        try (var files = Files.list(f.getParent())) {
            assertEquals(List.of(f), files.toList());
        }
    }
}
