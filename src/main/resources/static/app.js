// Interfaz web. Cada sección es una función que pide sus datos y devuelve los nodos que hay que pintar.
// Los textos que vienen de los datos entran siempre como texto, nunca como HTML.

const $ = id => document.getElementById(id);

/** Crea un elemento: h('td', {class: 'num'}, 'texto', otroNodo). Los hijos null se ignoran. */
const h = (tag, props = {}, ...children) => {
  const node = document.createElement(tag);
  Object.entries(props).forEach(([key, value]) => {
    if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else if (key in node && key !== 'list') node[key] = value;
    else node.setAttribute(key === 'class' ? 'class' : key, value);
  });
  node.append(...children.flat().filter(child => child != null));
  return node;
};

// ---------------------------------------------------------------- formato
const euros = new Intl.NumberFormat('es-ES', {style: 'currency', currency: 'EUR', useGrouping: 'always'});
const plain = new Intl.NumberFormat('es-ES', {minimumFractionDigits: 2, maximumFractionDigits: 2, useGrouping: false});
const money = value => value == null ? '—' : euros.format(value);
const date = iso => iso == null ? '—' : iso.split('-').reverse().join('/');
const count = (n, one, many) => `${n} ${n === 1 ? one : many}`;

// ---------------------------------------------------------------- servidor
const request = async (path, options = {}) => {
  const response = await fetch(`/api/${path}`, {...options, headers: {'X-Finanzas': '1', ...options.headers}})
    .catch(() => { throw new Error('El programa no responde. ¿Has cerrado su ventana? Vuelve a abrirlo y recarga esta página.'); });
  const body = response.headers.get('Content-Type')?.includes('json') ? await response.json() : null;
  if (!response.ok) throw new Error(body?.error ?? `Error ${response.status}`);
  return body;
};
const send = (method, path, body) =>
  request(path, {method, headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)});

// ---------------------------------------------------------------- piezas comunes
const notify = (text, isError = false) => {
  const notice = $('notice');
  notice.textContent = text;
  notice.className = isError ? 'error' : '';
  notice.hidden = !text;
  if (text) notice.scrollIntoView({block: 'nearest'});
};

/** Hace algo con el botón desactivado mientras tanto, y enseña el error si falla. */
const busy = async (button, work) => {
  notify('');
  button.disabled = true;
  try {
    await work();
  } catch (error) {
    notify(error.message, true);
  } finally {
    button.disabled = false;
  }
};

const amount = (value, extra = '') => h('td', {class: `num ${value < 0 ? 'negative' : ''} ${extra}`}, money(value));
const cell = (text, className = '') => h('td', {class: className}, text ?? '');

/** columns: ['Nombre', ['Importe', 'num']]; rows: listas de celdas. */
const table = (columns, rows) => h('div', {class: 'table'}, h('table', {},
  h('thead', {}, h('tr', {}, columns.map(column => {
    const [label, className = ''] = [column].flat();
    return h('th', {class: className, scope: 'col'}, label);
  }))),
  h('tbody', {}, rows.map(cells => cells instanceof Node ? cells : h('tr', {}, cells)))));

const refreshOverview = async () => {
  const overview = await request('overview');
  $('folder').textContent = overview.folder;
  $('pending').textContent = overview.uncategorized;
  $('pending').hidden = overview.uncategorized === 0;
  overview.guide.steps.forEach(step =>
    document.querySelector(`nav a[href="#${step.section}"]`).classList.toggle('done', step.done));
  return overview;
};

// ---------------------------------------------------------------- inicio
/** Qué hay que hacer en cada paso, para quien no se acuerde de un mes para otro. */
const help = {
  importar: ['Entra en la web de cada banco y bróker y descarga los ficheros de la tabla «Qué descargar», desde la fecha que se indica.',
    'Guárdalos en la carpeta raw de tus datos.', 'Arrástralos todos juntos a la página de Importar, mira qué entraría y pulsa «Importar».'],
  movimientos: ['Deja marcado «Solo sin categoría» y elige una para cada movimiento. Se guarda al momento.',
    'Si algo se ha clasificado mal, quita la marca, búscalo y cámbialo.'],
  patrimonio: ['Ten abiertas las webs de tus brókers.', 'Copia lo que vale hoy cada inversión y el efectivo de cada cuenta.',
    'Pulsa «Guardar la foto de hoy». También se guarda la previsión del año.'],
  excel: ['Pulsa «Generar el Excel» y luego «Descargar».', 'Si quieres verlo desde el móvil, súbelo a tu Drive.'],
};

const guideSteps = guide => {
  const current = guide.steps.findIndex(step => !step.done);
  const item = (step, index) => h('li', {class: step.done ? 'done' : index === current ? 'current' : 'later'},
    h('div', {class: 'mark', 'aria-hidden': 'true'}, step.done ? '✓' : String(index + 1)),
    h('div', {},
      h('strong', {}, step.title), h('span', {class: 'state'}, step.done ? ' Hecho' : index === current ? ' Te toca' : ' Después'),
      h('p', {class: 'muted'}, step.status),
      h('details', {open: index === current}, h('summary', {}, 'Cómo se hace'), h('ol', {}, help[step.section].map(text => h('li', {}, text)))),
      index === current ? h('a', {class: 'button', href: `#${step.section}`}, 'Empezar este paso') : null));
  return [
    h('h2', {}, current < 0 ? 'Estás al día' : `Te toca: ${guide.steps[current].title.replace(/^./, letter => letter.toLowerCase())}`),
    h('p', {class: 'muted'}, current < 0
      ? `No tienes que hacer nada hasta el ${date(guide.nextVisit)}. Si quieres actualizar antes, empieza por Importar.`
      : `Paso ${current + 1} de ${guide.steps.length}. Sigue el orden; lo que hagas se marca solo.`),
    h('ol', {class: 'guide'}, guide.steps.map(item))];
};

const home = async () => {
  const {guide, sources, summary} = await refreshOverview();
  const downloads = sources.length === 0 ? [] : [h('h3', {}, 'Qué descargar'),
    table(['De dónde', 'Qué fichero', 'Importado hasta', 'Descarga desde'], sources.map(s =>
      [cell(s.name), cell(s.file), cell(s.lastDate ? date(s.lastDate) : 'nada todavía', 'date'), cell(date(s.downloadFrom), 'date')]))];
  const supported = h('p', {class: 'muted'},
    'Se pueden importar: Santander e imaginBank (movimientos de la cuenta en Excel, .xls), Trade Republic (transacciones en CSV) y MyInvestor (movimientos en CSV).');
  if (!summary) return [...guideSteps(guide), ...(sources.length === 0 ? [h('h3', {}, 'Qué descargar'), supported] : downloads)];

  const figure = (label, value, note) =>
    h('div', {}, h('dt', {}, label), h('dd', {class: value < 0 ? 'negative' : ''}, money(value), h('div', {class: 'note'}, note)));
  return [
    ...guideSteps(guide), ...downloads,
    h('h3', {}, `Cómo va ${summary.year}`),
    h('dl', {class: 'figures'},
      figure('Patrimonio', summary.netWorth, summary.netWorthDate ? `el ${date(summary.netWorthDate)}` : 'sin ninguna foto todavía'),
      figure('Ahorrado', summary.actualSavings, count(summary.actualMonths, 'mes completo', 'meses completos')),
      figure('Ahorro previsto', summary.yearEndSavings, `al cerrar ${summary.year}`),
      figure('Patrimonio previsto', summary.yearEndNetWorth, `al cerrar ${summary.year}`)),
    summary.forecasts.length === 0 ? null : h('h3', {}, `Qué se preveía para ${summary.year}`),
    summary.forecasts.length === 0 ? null : table(
      ['Fecha', ['Ingresos', 'num'], ['Gastos', 'num'], ['Ahorro', 'num'], ['Patrimonio a fin de año', 'num']],
      summary.forecasts.map(f => [cell(f.actual ? 'Resultado real' : date(f.date), 'date'),
        amount(f.income), amount(f.expenses), amount(f.savings, 'total'), amount(f.yearEndNetWorth)])),
    summary.warnings.length === 0 ? null : h('h3', {}, 'Comprobaciones'),
    summary.warnings.length === 0 ? null : h('div', {class: 'notice warning'},
      summary.warnings.map(w => h('p', {}, h('strong', {}, `${w.name}: ${w.value}. `), w.detail))),
  ];
};

const operationTable = operations => table(['Fecha', 'Bróker', 'Concepto', ['Importe', 'num']], operations.map(o =>
  [cell(date(o.date), 'date'), cell(o.broker), cell(o.description), amount(o.amount)]));

// ---------------------------------------------------------------- 1. importar
const upload = (files, save) => {
  const form = new FormData();
  files.forEach(file => form.append('files', file));
  form.append('save', save);
  return request('import', {method: 'POST', body: form});
};

const importResult = (result, files, show) => {
  const nothingNew = result.movements.length + result.operations.length === 0;
  const save = h('button', {onclick: () => busy(save, async () => {
    const saved = await upload(files, true);
    await refreshOverview();
    show(importDone(saved));
  })}, 'Importar');
  return [
    h('h3', {}, 'Ficheros'),
    table(['Fichero', 'Cuenta', ['Nuevos', 'num'], ['Ya estaban', 'num']], result.files.map(f => f.supported
      ? [cell(f.name), cell(f.source), cell(String(f.added), 'num'), cell(f.alreadyPresent == null ? '' : String(f.alreadyPresent), 'num')]
      : [cell(f.name), cell('Formato no soportado: se ignora', 'review'), cell(''), cell('')])),
    result.skipped.length === 0 ? null : h('div', {class: 'notice warning'},
      h('strong', {}, count(result.skipped.length, 'movimiento no se importará', 'movimientos no se importarán')),
      h('p', {}, 'Son anteriores a lo último registrado de su cuenta y no están guardados. Si faltan de verdad, hay que añadirlos a mano en data/movements.csv.')),
    result.skipped.length === 0 ? null : table(['Fecha', 'Cuenta', 'Concepto', ['Importe', 'num']], result.skipped.map(m =>
      [cell(date(m.date), 'date'), cell(m.account), cell(m.description), amount(m.amount)])),
    nothingNew ? h('p', {class: 'notice'}, 'No hay nada nuevo: todo lo de estos ficheros ya estaba importado.')
      : h('div', {class: 'actions'}, save, h('span', {class: 'muted'}, 'Todavía no se ha guardado nada.')),
    result.movements.length === 0 ? null : h('h3', {}, count(result.movements.length, 'movimiento nuevo', 'movimientos nuevos')),
    result.movements.length === 0 ? null : table(['Fecha', 'Cuenta', 'Concepto', ['Importe', 'num'], 'Categoría', 'Según'],
      result.movements.map(m => [cell(date(m.date), 'date'), cell(m.account), cell(m.description), amount(m.amount),
        cell(m.category), cell(m.reason, m.reason.includes('REVISAR') ? 'review' : 'muted')])),
    result.operations.length === 0 ? null : h('h3', {}, count(result.operations.length, 'operación nueva', 'operaciones nuevas') + ' de brókers'),
    result.operations.length === 0 ? null : operationTable(result.operations),
  ];
};

const importDone = result => [
  h('div', {class: 'notice'}, h('strong', {}, 'Importado'),
    result.movements.length === 0 ? null : h('p', {}, count(result.movements.length, 'movimiento', 'movimientos')
      + (result.uncategorized > 0 ? `, ${result.uncategorized} sin categoría` : ', todos con categoría')),
    result.operations.length === 0 ? null
      : h('p', {}, `${count(result.operations.length, 'operación', 'operaciones')} de brókers`)),
  h('div', {class: 'actions'}, result.uncategorized > 0
    ? h('a', {class: 'button', href: '#movimientos'}, 'Poner categorías')
    : h('a', {class: 'button', href: '#patrimonio'}, 'Actualizar el patrimonio')),
];

const importing = async () => {
  await refreshOverview();
  const result = h('div', {'aria-live': 'polite'});
  const show = nodes => result.replaceChildren(...nodes.filter(node => node != null));
  const preview = async files => {
    if (files.length === 0) return;
    notify('');
    show([h('p', {class: 'muted'}, 'Leyendo…')]);
    try {
      show(importResult(await upload(files, false), files, show));
    } catch (error) {
      show([]);
      notify(error.message, true);
    }
  };
  // Se vacía al terminar para que volver a elegir el mismo fichero también cuente como cambio.
  const input = h('input', {type: 'file', multiple: true, accept: '.xls,.csv',
    onchange: () => preview([...input.files]).finally(() => { input.value = ''; })});
  const over = active => event => { event.preventDefault(); drop.classList.toggle('over', active); };
  const drop = h('label', {class: 'drop', ondragover: over(true), ondragleave: over(false),
    ondrop: event => { over(false)(event); preview([...event.dataTransfer.files]); }},
  h('strong', {}, 'Elige los extractos o arrástralos aquí'), 'Santander e imagin (.xls), Trade Republic y MyInvestor (.csv)', input);
  return [h('h2', {}, 'Importar extractos'),
    h('p', {class: 'muted'}, 'Primero verás qué entraría. Si un extracto repite días ya importados, no se duplica nada.'), drop, result];
};

// ---------------------------------------------------------------- 2. categorías
const movements = async () => {
  const {categories, uncategorized} = await refreshOverview();
  const result = h('div');
  const search = h('input', {type: 'search', placeholder: 'Buscar por concepto, importe, fecha o categoría', 'aria-label': 'Buscar'});
  const only = h('input', {type: 'checkbox', checked: uncategorized > 0});

  const row = m => {
    const options = categories.includes(m.category) ? categories : [m.category, ...categories];
    const state = h('span', {class: 'muted', role: 'status'});
    let current = m.category;
    const select = h('select', {'aria-label': `Categoría de ${m.description}`, onchange: () => busy(select, async () => {
      state.textContent = '';
      try {
        await send('PUT', `movements/${m.index}/category`, {key: m.key, category: select.value});
      } catch (error) {
        select.value = current; // lo que se ve es siempre lo que está guardado
        throw error;
      }
      current = select.value;
      state.textContent = ' Guardado';
      await refreshOverview();
    })}, options.map(name => h('option', {value: name, selected: name === m.category}, name)));
    return [cell(date(m.date), 'date'), cell(m.account), cell(m.description), amount(m.amount), h('td', {}, select, state)];
  };

  let latest = 0;
  const load = async () => {
    const turn = ++latest;
    try {
      const page = await request(`movements?${new URLSearchParams({text: search.value, uncategorized: only.checked})}`);
      if (turn !== latest) return; // ya se ha buscado otra cosa
      result.replaceChildren(...(page.total === 0
        ? only.checked && !search.value
          ? [h('p', {class: 'notice'}, 'Todos los movimientos tienen categoría.'),
            h('div', {class: 'actions'}, h('a', {class: 'button', href: '#inicio'}, 'Ver qué toca ahora'))]
          : [h('p', {class: 'notice'}, 'Ningún movimiento coincide.')]
        : [h('p', {class: 'muted'}, page.total > page.rows.length
          ? `${page.total} movimientos. Se ven los ${page.rows.length} más recientes.` : count(page.total, 'movimiento', 'movimientos')),
        table(['Fecha', 'Cuenta', 'Concepto', ['Importe', 'num'], 'Categoría'], page.rows.map(row))]));
    } catch (error) {
      notify(error.message, true);
    }
  };
  let timer;
  search.addEventListener('input', () => { clearTimeout(timer); timer = setTimeout(load, 250); });
  only.addEventListener('change', load);
  await load();
  return [h('h2', {}, 'Categorías'),
    h('p', {class: 'muted'}, 'Los cambios se guardan al momento, y el programa los recuerda para los próximos extractos.'),
    h('div', {class: 'actions'}, search, h('label', {}, only, ' Solo sin categoría')), result];
};

// ---------------------------------------------------------------- 3. patrimonio
const netWorth = async () => {
  await refreshOverview();
  const form = await request('snapshot');

  const brokerTable = broker => {
    const positionRow = p => {
      const input = (name, value, props = {}) => h('input', {name, value, autocomplete: 'off', ...props});
      const label = p.instrument || 'inversión nueva';
      const tr = h('tr', {},
        h('td', {}, p.isNew ? input('instrument', '', {class: 'wide', placeholder: 'Nombre', 'aria-label': 'Nombre'}) : p.instrument),
        h('td', {}, p.isNew ? input('isin', '', {placeholder: 'ISIN (opcional)', 'aria-label': 'ISIN'}) : p.isin),
        p.isNew ? cell('—', 'num') : amount(p.value),
        h('td', {}, input('value', p.newValue == null ? '' : plain.format(p.newValue), {class: 'num', inputMode: 'decimal', 'aria-label': `Valor hoy de ${label}`})),
        h('td', {}, p.type === 'EFECTIVO' ? ''
          : input('cost', p.cost == null ? '' : plain.format(p.cost), {class: 'num', inputMode: 'decimal', 'aria-label': `Invertido en ${label}`})));
      const value = (name, fallback) => tr.querySelector(`[name=${name}]`)?.value ?? fallback ?? '';
      tr.read = () => ({broker: broker.name, type: p.type, instrument: value('instrument', p.instrument), isin: value('isin', p.isin),
        value: value('value'), cost: value('cost', p.cost == null ? '' : plain.format(p.cost))});
      return tr;
    };
    const wrapper = table(['Inversión', 'ISIN', [`Valor el ${date(broker.lastDate)}`, 'num'], ['Valor hoy (€)', 'num'], ['Invertido (€)', 'num']],
      broker.positions.map(positionRow));
    const body = wrapper.querySelector('tbody');
    const add = h('button', {type: 'button', class: 'secondary', onclick: () => {
      const tr = positionRow({isNew: true, type: 'INVERSION', instrument: '', isin: '', cost: null});
      body.append(tr);
      tr.querySelector('input').focus();
    }}, 'Añadir inversión');
    const notes = [
      broker.updatedUntil == null ? null : h('p', {class: 'muted'}, `El efectivo y lo invertido están calculados con los movimientos importados hasta el ${date(broker.updatedUntil)}. Compáralos con la web antes de guardar.`),
      broker.unmatched.length === 0 ? null : h('div', {class: 'notice warning'},
        h('strong', {}, count(broker.unmatched.length, 'movimiento por revisar', 'movimientos por revisar')),
        h('p', {}, 'Cuentan en el efectivo, pero no se sabe cómo cambian lo invertido: pueden ser una venta, un fondo nuevo o dinero que has sacado. Si hace falta, corrígelo a mano.')),
      broker.unmatched.length === 0 ? null : operationTable(broker.unmatched)];
    return {nodes: [h('h3', {}, broker.name), ...notes, wrapper, h('div', {class: 'actions'}, add)], read: () => [...body.rows].map(tr => tr.read())};
  };

  const brokers = form.brokers.map(brokerTable);
  const others = form.others.map(o => ({name: o.name, last: o.lastValue,
    input: h('input', {class: 'num', inputMode: 'decimal', autocomplete: 'off', 'aria-label': `Saldo hoy de ${o.name}`})}));
  const result = h('div');
  const save = h('button', {}, 'Guardar la foto de hoy');
  const formNode = h('form', {onsubmit: event => {
    event.preventDefault();
    busy(save, async () => {
      const taken = await send('POST', 'snapshot', {positions: brokers.flatMap(b => b.read()),
        others: Object.fromEntries(others.map(o => [o.name, o.input.value]))});
      result.replaceChildren(
        h('div', {class: 'notice'}, h('strong', {}, `Foto del ${date(taken.date)} guardada: ${money(taken.total)}`),
          taken.forecast ? h('p', {}, `Con esto, el ahorro previsto del año es ${money(taken.forecast.savings)}.`) : null),
        h('div', {class: 'actions'}, h('a', {class: 'button', href: '#excel'}, 'Generar el Excel')));
      result.scrollIntoView({block: 'nearest'});
      await refreshOverview();
    });
  }},
  h('h3', {}, 'Bancos'),
  h('p', {class: 'muted'}, 'Salen solos del último extracto importado.'),
  table(['Cuenta', 'Último movimiento', ['Saldo', 'num']], form.banks.map(b => [cell(b.name), cell(date(b.lastDate), 'date'), amount(b.balance)])),
  brokers.flatMap(b => b.nodes),
  others.length === 0 ? null : h('h3', {}, 'Otras cuentas'),
  others.length === 0 ? null : table(['Cuenta', ['Última foto', 'num'], ['Saldo hoy (€)', 'num']], others.map(o => [cell(o.name), amount(o.last), h('td', {}, o.input)])),
  h('div', {class: 'actions'}, save), result);

  return [h('h2', {}, `Patrimonio a ${date(form.today)}`),
    h('p', {class: 'muted'}, 'Copia de la web de cada bróker lo que vale hoy cada inversión. Si ya no tienes alguna, pon 0. Si has comprado más, actualiza también lo invertido.'),
    formNode];
};

// ---------------------------------------------------------------- 4. excel
const excel = async () => {
  const {excelReady, summary, uncategorized} = await refreshOverview();
  const download = h('a', {class: 'button secondary', href: '/api/excel', hidden: !excelReady}, 'Descargar el último');
  const generate = h('button', {disabled: !summary, onclick: () => busy(generate, async () => {
    await request('excel', {method: 'POST'});
    download.hidden = false;
    download.textContent = 'Descargar';
    await refreshOverview();
    notify('Excel generado con los datos de ahora. También está en la carpeta out de tus datos.');
  })}, 'Generar el Excel');
  return [h('h2', {}, 'Excel'),
    h('p', {class: 'muted'}, 'Es una foto de tus datos para consultarlos donde quieras. Si lo editas, los cambios no vuelven aquí.'),
    uncategorized === 0 ? null : h('p', {class: 'notice warning'}, `${count(uncategorized, 'movimiento está', 'movimientos están')} sin categoría.`),
    h('div', {class: 'actions'}, generate, download)];
};

// ---------------------------------------------------------------- navegación
const sections = {inicio: home, importar: importing, movimientos: movements, patrimonio: netWorth, excel};

let navigation = 0;
const navigate = async () => {
  const name = location.hash.slice(1) in sections ? location.hash.slice(1) : 'inicio';
  const turn = ++navigation;
  notify('');
  document.querySelectorAll('nav a').forEach(link =>
    link.hash === `#${name}` ? link.setAttribute('aria-current', 'page') : link.removeAttribute('aria-current'));
  try {
    const nodes = await sections[name]();
    if (turn !== navigation) return; // ya se ha pasado a otra sección
    $('view').replaceChildren(...nodes.filter(node => node != null));
    $('view').focus({preventScroll: true});
    scrollTo(0, 0);
  } catch (error) {
    if (turn !== navigation) return;
    $('view').replaceChildren();
    notify(error.message, true);
  }
};

addEventListener('hashchange', navigate);
navigate();
