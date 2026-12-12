# finanzas

Finanzas personales como código. Ingesta los extractos de tus bancos, los normaliza a **un modelo común en CSV**, hace
**todos los cálculos** (ahorro, simulación de cierre de año, gasto por categoría, fiscal FIFO, validación) y genera un
**Excel** (`gastos_central.xlsx`) para consultarlo desde cualquier dispositivo.

```
extractos (.xls/.csv) ──parsers──▶ modelo común (movements.csv) ──▶ cálculos (computed/*.csv) ──▶ Excel
                                         ▲
                     categorización: reglas + lo que tú categorizaste antes
```

## Código y datos, separados

Este repo **solo tiene código** y unos datos de ejemplo de una persona ficticia (`ejemplo/`). Tus datos reales viven en
una carpeta aparte (tu "carpeta de datos"), que puedes versionar en un repo privado o no versionar:

```
~/finanzas-datos/            ← FINANZAS_HOME (o --root)
  data/                      fuente de verdad (CSV)
  reglas.csv                 tus reglas de categorización personales
  computed/                  resultados calculados (versionables: el diff es "cómo cambian tus números")
  raw/                       extractos descargados (no versionar)
  out/gastos_central.xlsx    Excel generado
```

## Uso

Requisitos: Java 21+ y Maven 3.9+. **Sin dependencias de runtime** (CSV, lectura de `.xls` y escritura de `.xlsx`
implementados en el proyecto).

```bash
mvn package                    # compila + tests
./fz --root ejemplo            # prueba completa con los datos ficticios → ejemplo/out/gastos_central.xlsx

export FINANZAS_HOME=~/finanzas-datos
./fz ingest ~/finanzas-datos/raw/*   # añade solo lo nuevo, ya categorizado (--dry-run para previsualizar)
./fz snapshot 2026-12-31 "Santander=1.234,56"   # foto de patrimonio (bancos: último saldo; brókers: positions.csv)
./fz                           # recalcula computed/ y genera el Excel
./fz status                    # fechas de corte por cuenta y avisos
./fz audit 2026                # cuánto acierta el categorizador contra tu histórico
```

Puedes descargar rangos solapados: por cuenta se ignora lo anterior a su último día registrado y ese último día se
compara apunte a apunte, así que nunca se duplica nada. Si el extracto trae movimientos anteriores que no están en el
ledger (p. ej. importas agosto después de septiembre), `ingest` no los añade, pero te avisa y los lista.

### Formatos soportados
| Fuente | Formato | Qué aporta |
|---|---|---|
| Santander | export `.xls` de movimientos | movimientos + saldo |
| imaginBank / CaixaBank | export `.xls` de movimientos | movimientos + saldo |
| Trade Republic | CSV de transacciones | operaciones (cálculo fiscal) |

Añadir un banco = un parser que devuelva `Movement` (ver `CLAUDE.md`).

## Ficheros de la carpeta de datos

| Fichero | Contenido |
|---|---|
| `data/movements.csv` | `fecha,cuenta,concepto,importe,saldo,categoria` — el modelo común |
| `data/categories.csv` | `categoria,grupo` — el grupo decide cómo cuenta cada categoría en los cálculos |
| `data/snapshots.csv` | `fecha,<cuenta1>,<cuenta2>,…` — fotos de patrimonio; las columnas son tus cuentas |
| `data/positions.csv` | posiciones de brókers por fecha (`INVERSION` / `EFECTIVO`) |
| `data/closed-years.csv` | ejercicios cerrados anteriores al ledger (saldos, ingresos, gastos) |
| `data/assumptions.csv` | supuestos de la simulación |
| `data/investment-plan.csv` | aportación mensual por activo |
| `data/tr-transactions.csv` | operaciones de Trade Republic |
| `reglas.csv` | reglas personales de categorización |

## Cómo se calcula

- **Grupos**: `NOMINA`, `ALQUILER`, `INGRESO_OTRO`, `INTERNO`, `SIN_IDENTIFICAR`, `PISO`, `EXTRAORDINARIO`, `GASTO`.
- **Simulación** del año en curso y el siguiente en dos bloques: *personal* (nómina − gasto recurrente − extraordinario)
  y *piso de alquiler* (alquiler − costes). Base real = **meses completos** cubiertos por los datos (el corte lo marca la
  cuenta más atrasada); extrapolación lineal y sin rentabilidad.
- Los traspasos entre cuentas propias y a brókers son `INTERNO`: no son gasto ni cambian el patrimonio.
- **Fiscal**: ganancias por FIFO (coste con comisión de compra, venta neta de comisión) + dividendos e intereses.
  Orientativo; contrástalo con el informe fiscal del bróker.
- **Validación**: sin categoría, categorías fuera de catálogo, fechas de corte, **saldo encadenado por día** (detecta
  huecos o duplicados) y coherencia foto ↔ posiciones.

## Categorización

Capas en orden: reglas `antes` → **memoria del histórico** (la última categoría que usaste para ese comercio) →
reglas `despues` → reglas `ultimo`. Primero tus reglas (`<datos>/reglas.csv`), luego las genéricas del programa
(`src/main/resources/reglas-genericas.csv`).

Sintaxis de `patron`: términos separados por ` & ` (todos deben cumplirse); `^texto` = empieza por; `!texto` = no contiene.

## Privacidad

- Los números de tarjeta se enmascaran al importar (`****1234`).
- El `.gitignore` bloquea `/data`, `/computed`, `/reglas.csv` y cualquier `.xls`/`.xlsx` por si ejecutas en la raíz.
