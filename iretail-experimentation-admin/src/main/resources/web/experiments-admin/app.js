// A/B experiments admin page. Talks to /api/admin/experiments on the host application, with the admin token in the
// X-Admin-Token header. Kept in its own file because the host's Content-Security-Policy allows scripts from its own
// origin only.
(function () {
  'use strict';

  const API = '/api/admin/experiments';
  const FILTERS = ['ALL', 'DRAFT', 'SCHEDULED', 'RUNNING', 'COMPLETED', 'STOPPED'];
  const state = { experiments: [], filter: 'ALL', editing: null, detailId: null };

  const $ = (id) => document.getElementById(id);

  // The admin console's theme: the template chosen in the shared UI settings, as the console applies it. Until the
  // settings arrive the page keeps the default template (nimbus).
  fetch('/api/ui-settings')
    .then((res) => (res.ok ? res.json() : null))
    .then((settings) => {
      if (settings && settings.template) {
        document.documentElement.dataset.template = settings.template;
      }
    })
    .catch(() => {});

  // The same key as the React admin console, so a token entered in either page works in both (same tab only).
  const TOKEN_KEY = 'nimbus.admin.token';
  const tokenInput = $('token');
  tokenInput.value = sessionStorage.getItem(TOKEN_KEY) || '';
  // Save the token as it is typed, but send it only when the entry is finished (Enter, or leaving the field). The
  // server counts every request with a wrong token, so a request per keystroke would lock this page out.
  tokenInput.addEventListener('input', () => {
    sessionStorage.setItem(TOKEN_KEY, tokenInput.value);
  });
  tokenInput.addEventListener('change', () => {
    load();
  });

  function message(text, ok) {
    const el = $('message');
    el.textContent = text || '';
    el.className = 'message' + (ok ? ' ok' : '');
    el.hidden = !text;
  }

  async function call(method, path, body) {
    const headers = { 'X-Admin-Token': tokenInput.value };
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    const res = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    if (res.status === 401) {
      throw new Error('Enter a valid admin token: the one set in NDC_ADMIN_TOKEN, or the demo token shown when the server starts.');
    }
    if (res.status === 429) {
      throw new Error('Too many wrong tokens. Wait a minute and try again.');
    }
    const text = await res.text();
    let data = null;
    try { data = text ? JSON.parse(text) : null; } catch (e) { data = { message: text }; }
    if (!res.ok) {
      const reason = (data && (data.message || data.error)) || ('HTTP ' + res.status);
      throw new Error(reason);
    }
    return data;
  }

  async function run(action) {
    try {
      message('');
      await action();
    } catch (e) {
      message(e.message, false);
    }
  }

  function label(s) {
    return s.charAt(0) + s.slice(1).toLowerCase();
  }

  // Deterministic: the existing flow, a hash of the shopper's identifier. Probabilistic: a random draw kept per shopper,
  // read with Bayesian estimates. Experiments saved before modes existed are deterministic.
  const MODE_HINTS = {
    DETERMINISTIC: 'Deterministic: each shopper\u2019s group is a fixed hash of their identifier, so it is the same on every server. ' +
      'Results are read with the frequentist test (p-value, interval, verdict).',
    PROBABILISTIC: 'Probabilistic: each shopper is put in a group at random the first time they are seen, and kept. ' +
      'Results add a Bayesian estimate: the probability that TEST is better, and a decision to scale, modify, continue or stop.'
  };

  function modeLabel(mode) {
    return mode === 'PROBABILISTIC' ? 'Probabilistic' : 'Deterministic';
  }

  function showModeHint(mode) {
    $('mode-hint').textContent = MODE_HINTS[mode] || MODE_HINTS.DETERMINISTIC;
  }

  function renderFilters() {
    const nav = $('filters');
    nav.innerHTML = '';
    FILTERS.forEach((f) => {
      const count = f === 'ALL' ? state.experiments.length
        : state.experiments.filter((e) => e.status === f).length;
      const b = document.createElement('button');
      b.textContent = (f === 'ALL' ? 'All' : label(f)) + ' ' + count;
      if (state.filter === f) b.classList.add('active');
      b.addEventListener('click', () => { state.filter = f; render(); });
      nav.appendChild(b);
    });
  }

  function render() {
    renderFilters();
    const rows = $('rows');
    rows.innerHTML = '';
    const shown = state.experiments.filter((e) => state.filter === 'ALL' || e.status === state.filter);
    if (shown.length === 0) {
      const tr = document.createElement('tr');
      tr.innerHTML = '<td colspan="11">Nothing here yet.</td>';
      rows.appendChild(tr);
    }
    shown.forEach((e) => {
      const tr = document.createElement('tr');
      const shoppers = e.shoppers || {};
      tr.innerHTML = `
        <td>${esc(e.id)}</td>
        <td>${esc(e.name)}</td>
        <td>${esc(modeLabel(e.mode))}</td>
        <td><span class="status ${esc(e.status)}">${label(e.status)}</span></td>
        <td>${esc(e.startDate)} to ${esc(e.endDate)}</td>
        <td class="num">${esc(e.testPercent)}</td>
        <td class="num">${esc(e.discountPercent)}</td>
        <td class="num">${esc(shoppers.TEST || 0)}</td>
        <td class="num">${esc(shoppers.CONTROL || 0)}</td>
        <td class="num">${esc(e.version)}</td>
        <td class="actions"></td>`;
      const actions = tr.querySelector('.actions');
      addButton(actions, 'Results', () => showDetails(e.id));
      if (e.status === 'DRAFT' || e.status === 'STOPPED') {
        addButton(actions, 'Edit', () => openEditor(e));
      }
      if (e.status === 'DRAFT' || e.status === 'STOPPED') {
        addButton(actions, 'Schedule', () => run(async () => {
          await call('POST', API + '/' + encodeURIComponent(e.id) + '/schedule', { version: e.version });
          message(e.id + ' scheduled.', true);
          await load();
        }));
      }
      if (e.status === 'SCHEDULED' || e.status === 'RUNNING') {
        addButton(actions, 'Stop', () => run(async () => {
          await call('POST', API + '/' + encodeURIComponent(e.id) + '/stop', { version: e.version });
          message(e.id + ' stopped.', true);
          await load();
        }));
      }
      if (e.status === 'DRAFT' || e.status === 'STOPPED') {
        addButton(actions, 'Delete', () => run(async () => {
          if (!confirm('Delete ' + e.id + '?')) return;
          await call('DELETE', API + '/' + encodeURIComponent(e.id));
          message(e.id + ' deleted.', true);
          await load();
        }), 'danger');
      }
      rows.appendChild(tr);
    });
  }

  function addButton(parent, text, onClick, extraClass) {
    const b = document.createElement('button');
    b.textContent = text;
    if (extraClass) b.classList.add(extraClass);
    b.addEventListener('click', onClick);
    parent.appendChild(b);
  }

  function esc(v) {
    return String(v === null || v === undefined ? '' : v)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  async function load() {
    // No token yet: do not call the server, since an empty token is a wrong token to it.
    if (!tokenInput.value) {
      message('Enter the admin token to load experiments.', false);
      return;
    }
    await run(async () => {
      state.experiments = await call('GET', API);
      render();
    });
  }

  // ---- create and change a draft -----------------------------------------------------------------------------

  function openEditor(e) {
    state.editing = e || null;
    const form = $('form');
    form.reset();
    $('editor-title').textContent = e ? 'Edit ' + e.id : 'New experiment';
    if (e) {
      form.name.value = e.name || '';
      form.description.value = e.description || '';
      form.mode.value = e.mode || 'DETERMINISTIC';
      form.startDate.value = e.startDate || '';
      form.endDate.value = e.endDate || '';
      form.testPercent.value = e.testPercent;
      form.kind.value = e.kind || 'FLIGHT';
      form.origins.value = (e.origins || []).join(', ');
      form.destinations.value = (e.destinations || []).join(', ');
      form.discountPercent.value = e.discountPercent;
      form.metric.value = e.metric || 'REVENUE_PER_SHOPPER';
      form.minimumEffectPercent.value = e.minimumEffectPercent;
      form.fallbackHierarchy.value = (e.fallbackHierarchy || []).join(', ');
    } else {
      form.kind.value = 'FLIGHT';
      form.metric.value = 'REVENUE_PER_SHOPPER';
      form.mode.value = 'DETERMINISTIC';
    }
    showModeHint(form.mode.value);
    $('editor').hidden = false;
    $('editor').scrollIntoView({ behavior: 'smooth' });
  }

  function closeEditor() {
    $('editor').hidden = true;
    state.editing = null;
  }

  function list(text) {
    return text.split(',').map((s) => s.trim()).filter((s) => s.length > 0);
  }

  $('new').addEventListener('click', () => openEditor(null));
  $('form').mode.addEventListener('change', (ev) => showModeHint(ev.target.value));
  $('cancel').addEventListener('click', closeEditor);
  $('form').addEventListener('submit', (ev) => {
    ev.preventDefault();
    const f = ev.target;
    const body = {
      name: f.name.value.trim(),
      description: f.description.value.trim() || null,
      mode: f.mode.value,
      startDate: f.startDate.value,
      endDate: f.endDate.value,
      testPercent: Number(f.testPercent.value),
      kind: f.kind.value.trim(),
      origins: list(f.origins.value),
      destinations: list(f.destinations.value),
      discountPercent: f.discountPercent.value,
      metric: f.metric.value,
      minimumEffectPercent: f.minimumEffectPercent.value,
      fallbackHierarchy: list(f.fallbackHierarchy.value)
    };
    run(async () => {
      if (state.editing) {
        body.version = state.editing.version;
        await call('PUT', API + '/' + encodeURIComponent(state.editing.id), body);
        message(state.editing.id + ' saved.', true);
      } else {
        const created = await call('POST', API, body);
        message(created.id + ' saved as a draft.', true);
      }
      closeEditor();
      await load();
    });
  });

  // ---- results and the decision log -------------------------------------------------------------------------

  const VERDICTS = {
    MEETS_TARGET: { label: 'Meets target', tone: 'good' },
    POSITIVE_BELOW_TARGET: { label: 'Positive, below target', tone: 'good' },
    NEGATIVE: { label: 'Negative', tone: 'bad' },
    SAMPLE_RATIO_MISMATCH: { label: 'Sample ratio mismatch', tone: 'bad' },
    INCONCLUSIVE: { label: 'Inconclusive', tone: 'neutral' },
    NOT_ENOUGH_DATA: { label: 'Not enough data', tone: 'neutral' }
  };

  const hasValue = (v) => v !== null && v !== undefined && v !== '' && !Number.isNaN(Number(v));

  function fmt(v, digits) {
    return hasValue(v) ? Number(v).toLocaleString(undefined, { minimumFractionDigits: digits, maximumFractionDigits: digits }) : '\u2014';
  }

  function pct(v, digits) {
    return hasValue(v) ? fmt(v, digits === undefined ? 2 : digits) + '%' : '\u2014';
  }

  function pValue(v) {
    if (!hasValue(v)) return '\u2014';
    return Number(v) < 0.001 ? '< 0.001' : fmt(v, 3);
  }

  function signedPct(v) {
    return hasValue(v) ? (Number(v) > 0 ? '+' : '') + pct(v) : '\u2014';
  }

  function tile(title, value, hint, extraClass) {
    return `<div class="tile ${extraClass || ''}"><span class="tile-title">${esc(title)}</span>` +
      `<span class="tile-value">${esc(value)}</span><span class="tile-hint">${esc(hint)}</span></div>`;
  }

  function comparisonRow(name, c) {
    if (!c) return '';
    const interval = hasValue(c.ci95LowPercent) && hasValue(c.ci95HighPercent)
      ? `${pct(c.ci95LowPercent)} to ${pct(c.ci95HighPercent)}` : '\u2014';
    return `<tr><td>${esc(name)}</td><td class="num">${fmt(c.test, 4)}</td><td class="num">${fmt(c.control, 4)}</td>` +
      `<td class="num">${signedPct(c.percentLift)}</td><td class="num">${esc(interval)}</td>` +
      `<td class="num">${pValue(c.pValue)}</td></tr>`;
  }

  // Price elasticity from the randomized fare cut: how much buying changes when TEST pays the discounted fare.
  // |elasticity| above 1 means a cut of this size raises revenue per shopper. Shown only for probabilistic experiments.
  function renderElasticity(e) {
    if (!e || !hasValue(e.elasticity)) {
      return `<h3>Price elasticity (95% interval)</h3>
        <p class="muted small">Not estimable yet: each cohort needs at least one buyer and the experiment needs a discount.</p>`;
    }
    const interval = `${fmt(e.ci95Low, 2)} to ${fmt(e.ci95High, 2)}`;
    const significant = e.ci95Low > 0 || e.ci95High < 0;
    const elastic = Math.abs(e.elasticity) > 1;
    let tone;
    let reading;
    if (!significant) {
      tone = 'neutral';
      reading = 'The 95% interval includes zero, so the evidence does not yet show that the discount changes buying.';
    } else if (elastic) {
      tone = 'good';
      reading = 'Buying is elastic: the discount raises buying by more, in percent, than the fare it gives up.';
    } else {
      tone = 'warn';
      reading = 'Buying is not very sensitive to the fare: the discount costs more revenue than it brings in buyers.';
    }
    return `<h3>Price elasticity (95% interval)</h3>
      <div class="verdict ${tone}">
        <strong>Elasticity ${fmt(e.elasticity, 2)}</strong>
        <span>${esc(reading)}</span>
      </div>
      <p class="muted small">95% interval ${esc(interval)} · z ${fmt(e.zScore, 2)} · from the TEST and CONTROL booking rates at the discounted price.</p>`;
  }

  function renderResults(r) {
    const verdict = VERDICTS[r.verdict] || { label: r.verdict, tone: 'neutral' };
    const primary = r.primary || {};
    const sr = r.sampleRatio || {};
    const cohorts = r.cohorts || [];
    const metricName = String(r.metric || '').replace(/_/g, ' ').toLowerCase();

    const tiles = [
      tile('Lift in ' + metricName, signedPct(primary.percentLift),
        'Minimum effect to act on: ' + pct(r.minimumEffectPercent)),
      tile('95% interval', hasValue(primary.ci95LowPercent) && hasValue(primary.ci95HighPercent)
        ? `${pct(primary.ci95LowPercent)} to ${pct(primary.ci95HighPercent)}` : '\u2014',
        'The lower end must clear the minimum effect to meet target'),
      tile('p-value', pValue(primary.pValue), 'Below 0.05 usually means the difference is not chance'),
      tile('TEST share of shoppers', pct(sr.observedTestPercent, 1),
        'Expected ' + (hasValue(sr.expectedTestPercent) ? sr.expectedTestPercent + '%' : '\u2014') +
        (sr.mismatch ? ' \u2014 split is off' : ''), sr.mismatch ? 'warn' : ''),
      tile('Conversion lift to break even', pct(r.breakEvenConversionLiftPercent),
        'Needed to keep revenue per shopper level'),
      tile('Conversion lift for target', pct(r.targetConversionLiftPercent),
        'Needed to raise revenue per shopper by the minimum effect')
    ].join('');

    const cohortRows = cohorts.map((c) =>
      `<tr><td>${esc(c.cohort)}</td><td class="num">${fmt(c.shoppers, 0)}</td><td class="num">${fmt(c.buyers, 0)}</td>` +
      `<td class="num">${fmt(c.orders, 0)}</td><td class="num">${fmt(c.revenue, 2)}</td>` +
      `<td class="num">${fmt(c.revenuePerShopper, 2)}</td><td class="num">${pct(c.conversionRatePercent)}</td>` +
      `<td class="num">${fmt(c.averageOrderValue, 2)}</td></tr>`).join('');

    const comparisons = comparisonRow('Revenue per shopper', r.revenuePerShopper) +
      comparisonRow('Conversion rate', r.conversionRate);

    $('results').innerHTML = `
      ${renderBayesian(r.bayesian)}
      ${r.bayesian ? '<h3>Frequentist check</h3>' : ''}
      <div class="verdict ${verdict.tone}">
        <strong>${esc(verdict.label)}</strong>
        <span>${esc(r.explanation || '')}</span>
      </div>
      <div class="tiles">${tiles}</div>
      ${r.bayesian ? renderElasticity(r.elasticity) : ''}
      <h3>Cohorts</h3>
      <div class="table-wrap"><table>
        <thead><tr><th>Cohort</th><th>Shoppers</th><th>Buyers</th><th>Orders</th><th>Revenue</th>
          <th>Revenue per shopper</th><th>Conversion</th><th>Average order</th></tr></thead>
        <tbody>${cohortRows || '<tr><td colspan="8">No shoppers yet.</td></tr>'}</tbody>
      </table></div>
      <h3>Metrics</h3>
      <div class="table-wrap"><table>
        <thead><tr><th>Metric</th><th>TEST</th><th>CONTROL</th><th>Lift</th><th>95% interval</th><th>p-value</th></tr></thead>
        <tbody>${comparisons || '<tr><td colspan="6">No comparison yet.</td></tr>'}</tbody>
      </table></div>
      <p class="muted small">As of ${esc(r.asOf || '\u2014')}. Status: ${esc(r.status || '\u2014')}.</p>
      <details class="raw">
        <summary>Raw JSON</summary>
        <pre>${esc(JSON.stringify(r, null, 2))}</pre>
      </details>`;
  }

  // The Bayesian estimate of a probabilistic experiment: the probability TEST is better, the lift, and the decision.
  // Shown only when the results carry one, so a deterministic experiment looks as it always did.
  const DECISIONS = {
    COLLECT_MORE_DATA: { label: 'Collect more data', tone: 'neutral' },
    SCALE: { label: 'Scale', tone: 'good' },
    MODIFY: { label: 'Modify', tone: 'good' },
    CONTINUE: { label: 'Continue', tone: 'neutral' },
    STOP: { label: 'Stop', tone: 'bad' }
  };

  function bayesLift(name, lift) {
    if (!lift) return '';
    const probability = hasValue(lift.probabilityPositive) ? (100 * Number(lift.probabilityPositive)).toFixed(1) + '%' : '\u2014';
    const interval = hasValue(lift.credibleLow95Percent) && hasValue(lift.credibleHigh95Percent)
      ? `${signedPct(lift.credibleLow95Percent)} to ${signedPct(lift.credibleHigh95Percent)}` : '\u2014';
    return `<tr><td>${esc(name)}</td><td class="num">${esc(probability)}</td>` +
      `<td class="num">${signedPct(lift.medianLiftPercent)}</td><td class="num">${esc(interval)}</td></tr>`;
  }

  function renderBayesian(b) {
    if (!b) return '';
    const decision = DECISIONS[b.decision] || { label: b.decision, tone: 'neutral' };
    return `
      <h3>Bayesian estimate (probabilistic)</h3>
      <div class="verdict ${decision.tone}">
        <strong>${esc(decision.label)}</strong>
        <span>${esc(b.explanation || '')}</span>
      </div>
      <div class="table-wrap"><table>
        <thead><tr><th>Lift in</th><th>Probability TEST is better</th><th>Median lift</th><th>95% credible interval</th></tr></thead>
        <tbody>${bayesLift('Conversion rate', b.conversion)}${bayesLift('Revenue per shopper', b.revenue) ||
          '<tr><td colspan="4">Revenue not computable yet.</td></tr>'}</tbody>
      </table></div>`;
  }

  async function showDetails(id) {
    state.detailId = id;
    $('details').hidden = false;
    $('details-title').textContent = id;
    $('results').textContent = 'Loading...';
    $('decisions').textContent = 'Not loaded.';
    try {
      message('');
      const results = await call('GET', API + '/' + encodeURIComponent(id) + '/results');
      renderResults(results);
    } catch (e) {
      $('results').textContent = 'Results are not available.';
      message(e.message, false);
    }
    $('details').scrollIntoView({ behavior: 'smooth' });
  }

  $('details-close').addEventListener('click', () => { $('details').hidden = true; });
  $('trace').addEventListener('submit', (ev) => {
    ev.preventDefault();
    const f = ev.target;
    const q = new URLSearchParams();
    if (f.identifier.value.trim()) q.set('identifier', f.identifier.value.trim());
    if (f.cohort.value) q.set('cohort', f.cohort.value);
    run(async () => {
      const log = await call('GET', API + '/' + encodeURIComponent(state.detailId) + '/decisions?' + q.toString());
      $('decisions').textContent = JSON.stringify(log, null, 2);
    });
  });

  load();
})();
