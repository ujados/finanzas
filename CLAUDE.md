# CLAUDE.md — finanzas

Herramienta de finanzas personales: ingesta de extractos bancarios a un modelo común en CSV, cálculos en Java y
generación de `gastos_central.xlsx`. Los identificadores del código Java van en
inglés; los comentarios, mensajes, docs, columnas y valores de los CSV y textos del Excel, en español.

## Reglas
- **Este repo no contiene datos personales.** Los datos reales viven en una carpeta aparte (`--root` o `FINANZAS_HOME`).
  Para probar, usa `ejemplo/` (persona ficticia). No añadir nunca nombres, IBAN, tarjetas, importes reales ni reglas
  personales al repo; el `.gitignore` bloquea `/data`, `/computed`, `/reglas.csv`, `*.xls(x)`.
- La fuente de verdad son los CSV de la carpeta de datos. El Excel es una vista generada.
- Spring Boot es solo para la interfaz web (`finanzas.web`). Los cálculos, la ingesta y la CLI no dependen de él ni de
  ninguna otra librería (CSV, `.xls` y `.xlsx` están hechos a mano). No añadir más librerías sin hablarlo.
- La CLI y la web son dos entradas a las mismas operaciones: lo que lee, calcula y guarda va en `Workspace`, no en ellas.
- Importes con `BigDecimal`. En CSV: punto decimal, sin separador de miles.
- Reglas genéricas de categorización en `src/main/resources/reglas-genericas.csv`; las personales en `<datos>/reglas.csv`.

## Comandos
- `mvn package` — compila + tests (ejecutar desde la raíz: `ExampleDataTest` lee `ejemplo/`).
- `./fz --root ejemplo` — pipeline completo sobre el ejemplo. `./fz status`, `./fz audit <año>`.
- `./fz --root ejemplo web` — interfaz web en http://localhost:8750 (página en `src/main/resources/static`, sin compilar).

## Añadir un banco nuevo
Un parser en `ingest/` que convierta el export a `Movement` (date, account, description, amount, balance) y su detección
en `BankParsers.parse`. Todo lo demás (dedup, categorización, cálculos, Excel) funciona sin cambios.
