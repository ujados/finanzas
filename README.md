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
  copias/                    copia diaria de data/ que hace la interfaz web
```

## Uso

Requisitos: Java 21+ y Maven 3.9+. La interfaz web usa Spring Boot; todo lo demás va **sin dependencias** (CSV, lectura de
`.xls` y escritura de `.xlsx` implementados en el proyecto).

### En el navegador

```bash
mvn package                                              # una vez, o al cambiar el código
java -jar target/finanzas.jar web --root <tu carpeta>    # abre http://localhost:8750 (--port para otro puerto)
```

*Inicio* te dice qué paso toca (importar, categorías, foto, Excel) y qué ficheros descargar y desde qué día; lo deduce de los
datos, así que no hay que marcar nada. Desde ahí puedes importar extractos (viendo antes qué entraría), poner categorías, hacer la foto de patrimonio con los
valores de los brókers y generar el Excel. Solo funciona desde ese ordenador. Antes del primer cambio de cada día guarda
una copia de `data/` en `copias/<fecha>/`; para volver atrás, copia esos ficheros a `data/`.

### Con Docker (en cualquier ordenador)

Solo hace falta [Docker Desktop](https://www.docker.com/products/docker-desktop/); ni Java ni Maven. Pon la carpeta del código y
tu carpeta de datos una al lado de la otra (`finanzas/` y `finanzas-datos/`). Si empiezas de cero, crea
`finanzas-datos/` vacía: la primera vez se llena sola con el catálogo de categorías y una carpeta `raw/` para los
extractos. Luego, dentro de `finanzas/`:

    docker compose up -d        # la primera vez compila; tarda unos minutos

Abre http://localhost:8750. Para probarlo antes con la persona ficticia del repo: `FINANZAS_DATOS=./ejemplo docker compose up -d`. Se queda arrancado y vuelve a arrancar con Docker; para pararlo, `docker compose down`. Si
tus datos están en otro sitio: `FINANZAS_DATOS=/ruta/a/tus/datos docker compose up -d`. (En PowerShell, la variable va antes: `$env:FINANZAS_DATOS="./ejemplo"; docker compose up -d`.) Tras cambiar el código,
`docker compose up -d --build`.

La imagen solo lleva el programa: tus datos se quedan en tu carpeta y el contenedor trabaja directamente sobre ella. La
página solo se abre desde ese mismo ordenador.

### Por comandos

```bash
mvn package                    # compila + tests
./fz --root ejemplo            # prueba completa con los datos ficticios → ejemplo/out/gastos_central.xlsx

export FINANZAS_HOME=~/finanzas-datos
./fz ingest ~/finanzas-datos/raw/*   # añade solo lo nuevo, ya categorizado (--dry-run para previsualizar)
./fz snapshot 2026-12-31 "Santander=1.234,56"   # foto de patrimonio (bancos: último saldo; brókers: positions.csv) y previsión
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
| MyInvestor | CSV de movimientos de la cuenta | efectivo y lo invertido en cada fondo (no lo que valen) |

Añadir un banco = un parser que devuelva `Movement` (ver `CLAUDE.md`).

## Ficheros de la carpeta de datos

| Fichero | Contenido |
|---|---|
| `data/movements.csv` | `fecha,cuenta,concepto,importe,saldo,categoria` — el modelo común |
| `data/categories.csv` | `categoria,grupo` — el grupo decide cómo cuenta cada categoría en los cálculos |
| `data/snapshots.csv` | `fecha,<cuenta1>,<cuenta2>,…` — fotos de patrimonio; las columnas son tus cuentas |
| `data/forecasts.csv` | previsión de cierre de cada fecha; la añade `snapshot` |
| `data/positions.csv` | posiciones de brókers por fecha (`INVERSION` / `EFECTIVO`) |
| `data/closed-years.csv` | ejercicios cerrados anteriores al ledger (saldos, ingresos, gastos) |
| `data/assumptions.csv` | supuestos de la simulación |
| `data/investment-plan.csv` | aportación mensual por activo |
| `data/tr-transactions.csv` | operaciones de Trade Republic |
| `data/broker-movements.csv` | movimientos de la cuenta de MyInvestor; desde la última foto, la web calcula con ellos el efectivo y lo invertido |
| `reglas.csv` | reglas personales de categorización |

## Cómo se calcula

- **Grupos**: `NOMINA`, `ALQUILER`, `INGRESO_OTRO`, `INTERNO`, `SIN_IDENTIFICAR`, `PISO`, `EXTRAORDINARIO`, `GASTO`.
- **Simulación** del año en curso y el siguiente en dos bloques: *personal* (nómina − gasto recurrente − extraordinario)
  y *piso de alquiler* (alquiler − costes). Base real = **meses completos** cubiertos por los datos (el corte lo marca la
  cuenta más atrasada); extrapolación lineal y sin rentabilidad.
- **Previsiones**: cada `snapshot` guarda la previsión de cierre de ese día, y la hoja *Previsiones* del Excel compara todas
  las del año con la última o, cuando ya hay datos del año siguiente en todas las cuentas, con el resultado real. Solo se
  compara el escenario `principal`; con otro nombre en `escenario` puedes anotar a mano alternativas. Una foto con fecha
  anterior a la última no guarda previsión.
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
