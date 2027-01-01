// Live behavior for the mesh page: map, node table, message tabs, sending, and server-sent updates.
// The page arrives fully rendered by Qute; this script keeps it current.
(() => {
  'use strict';

  const ME = document.body.dataset.me;
  const MAX_BYTES = Number(document.body.dataset.maxBytes) || 200;
  const RECENT_S = 15 * 60;
  const nodes = new Map();
  JSON.parse(document.getElementById('nodes-data').textContent).forEach(n => nodes.set(n.id, n));

  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));
  const nowS = () => Date.now() / 1000;

  // ---------- times ----------
  function ago(ms) {
    if (!ms) return '';
    const s = Math.max(0, (Date.now() - ms) / 1000);
    if (s < 60) return Math.floor(s) + 's ago';
    if (s < 3600) return Math.floor(s / 60) + 'm ago';
    if (s < 86400) return Math.floor(s / 3600) + 'h ago';
    return Math.floor(s / 86400) + 'd ago';
  }
  const clock = ms => new Date(ms).toLocaleString([], { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
  function refreshTimes() {
    $$('[data-ago]').forEach(el => { el.textContent = ago(Number(el.dataset.ago)); });
  }
  $$('[data-clock]').forEach(el => { el.textContent = clock(Number(el.dataset.clock)); });

  // ---------- formatting ----------
  const ageClass = n => {
    if (!n.lastHeard) return 'old';
    const s = nowS() - n.lastHeard;
    return s < RECENT_S ? 'fresh' : s < 7200 ? 'recent' : 'old';
  };
  const COLORS = { fresh: '#2e9d4f', recent: '#d99a00', old: '#8a8f98' };
  const hopsText = n => n.hopsAway == null ? '' : String(n.hopsAway);
  const hopsLong = n => n.hopsAway == null ? 'hops unknown' : n.hopsAway === 0 ? 'heard directly' : n.hopsAway + (n.hopsAway === 1 ? ' hop' : ' hops');
  const hasPos = n => n.latitude != null && n.longitude != null;
  // Owners can share an approximate position: it is snapped to the centre of a grid square whose size
  // depends on precisionBits (32 = exact). Same figures as the Java side and the Meshtastic apps.
  const accuracyMeters = n => {
    const b = n.precisionBits;
    if (b == null || b <= 0 || b >= 32) return null;
    return Math.pow(2, 32 - b) * 1e-7 * 111320 / 2;
  };
  const accuracyText = m => {
    if (m < 1000) return '±' + (m < 100 ? Math.round(m) : Math.round(m / 10) * 10) + ' m';
    const km = m / 1000;
    return '±' + (km < 10 ? km.toFixed(1) : Math.round(km)) + ' km';
  };
  const posText = n => {
    if (!hasPos(n)) return 'N/A';
    const acc = accuracyMeters(n);
    return n.latitude.toFixed(4) + ', ' + n.longitude.toFixed(4) + (acc == null ? '' : ' ' + accuracyText(acc));
  };
  const snrText = n => n.snr == null ? '' : n.snr.toFixed(1);
  const battText = n => n.batteryLevel == null ? '' : n.batteryLevel > 100 ? 'powered' : n.batteryLevel + '%';
  const hwText = n => (n.hwModel === 'UNSET' ? '' : n.hwModel) || '';
  const roleText = n => n.hasUser ? n.role : '';
  function el(tag, text, cls) {
    const e = document.createElement(tag);
    if (text != null) e.textContent = text;
    if (cls) e.className = cls;
    return e;
  }

  // ---------- map ----------
  const map = L.map('map', { worldCopyJump: true });
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 18,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
  }).addTo(map);
  const markers = new Map();
  const circles = new Map(); // accuracy circles, one per node with an approximate position
  const circleLayer = L.layerGroup().addTo(map);
  const showCircles = $('#show-accuracy');
  showCircles.addEventListener('change', () => {
    if (showCircles.checked) circleLayer.addTo(map); else circleLayer.remove();
  });

  function upsertCircle(n, color) {
    let c = circles.get(n.id);
    const acc = hasPos(n) ? accuracyMeters(n) : null;
    if (acc == null) {
      if (c) { c.remove(); circles.delete(n.id); }
      return;
    }
    const ll = [n.latitude, n.longitude];
    if (!c) {
      c = L.circle(ll, { radius: acc, weight: 1, fillOpacity: 0.06, interactive: false });
      circleLayer.addLayer(c);
      circles.set(n.id, c);
    } else {
      c.setLatLng(ll);
      c.setRadius(acc);
    }
    c.setStyle({ color, fillColor: color });
  }

  function popupFor(id) {
    const n = nodes.get(id);
    const div = el('div', null, 'popup');
    if (!n) return div;
    const title = el('div', null, 'p-title');
    title.append(el('strong', n.name), document.createTextNode(n.shortName ? ' (' + n.shortName + ')' : ''));
    div.append(title, el('div', n.id + (hwText(n) ? ' · ' + hwText(n) : ''), 'mono'));
    const parts = [hopsLong(n)];
    if (n.snr != null) parts.push('SNR ' + snrText(n) + ' dB');
    if (n.lastHeard) parts.push(ago(n.lastHeard * 1000));
    if (n.viaMqtt) parts.push('via MQTT');
    div.append(el('div', parts.join(' · ')));
    const more = [];
    if (roleText(n)) more.push('role ' + roleText(n));
    if (battText(n)) more.push('battery ' + battText(n));
    if (n.altitude != null) more.push(n.altitude + ' m');
    if (hasPos(n)) {
      const acc = accuracyMeters(n);
      more.push(acc != null ? 'position approximate, ' + accuracyText(acc)
        : n.precisionBits >= 32 ? 'position exact' : 'position precision unknown');
    }
    if (more.length) div.append(el('div', more.join(' · ')));
    if (n.id !== ME) {
      const b = el('button', 'Send DM', 'dm');
      b.type = 'button';
      b.addEventListener('click', () => { setDest('node:' + n.id); $('#text').focus(); });
      const t = el('button', 'Traceroute', 'trace');
      t.type = 'button';
      t.addEventListener('click', () => traceroute(n.id));
      div.append(b, document.createTextNode(' '), t);
    }
    return div;
  }

  function upsertMarker(n) {
    let m = markers.get(n.id);
    if (n.latitude == null || n.longitude == null) {
      if (m) { m.remove(); markers.delete(n.id); }
      upsertCircle(n, null);
      return;
    }
    const ll = [n.latitude, n.longitude];
    if (!m) {
      if (n.id === ME) {
        m = L.marker(ll, { icon: L.divIcon({ className: 'me-icon', html: '★', iconSize: [26, 26] }), zIndexOffset: 1000 });
      } else {
        m = L.circleMarker(ll, { radius: 7, weight: 2, fillOpacity: 0.75 });
      }
      m.bindPopup(() => popupFor(n.id));
      m.addTo(map);
      markers.set(n.id, m);
    } else {
      m.setLatLng(ll);
    }
    const color = COLORS[ageClass(n)];
    if (m.setStyle) m.setStyle({ color, fillColor: color });
    upsertCircle(n, n.id === ME ? '#f0b429' : color);
  }

  function initialView() {
    const me = nodes.get(ME);
    if (me && me.latitude != null) { map.setView([me.latitude, me.longitude], 10); return; }
    const first = Array.from(nodes.values()).find(n => n.latitude != null);
    map.setView(first ? [first.latitude, first.longitude] : [39.8, -98.6], first ? 10 : 4); // fallback: middle of the US
  }

  // ---------- node table ----------
  const tbody = $('#nodes tbody');
  const rowTpl = $('#row-tpl');
  let sortKey = 'heard';
  let sortDir = -1;

  function renderRow(tr, n) {
    tr.dataset.id = n.id;
    tr.dataset.name = (n.name + ' ' + n.shortName + ' ' + n.id).toLowerCase();
    tr.dataset.sname = n.name.toLowerCase();
    tr.dataset.hops = n.hopsAway == null ? 99 : n.hopsAway;
    tr.dataset.snr = n.snr == null ? -999 : n.snr;
    tr.dataset.heard = n.lastHeard || 0;
    tr.dataset.hw = hwText(n);
    tr.dataset.role = roleText(n);
    tr.dataset.batt = n.batteryLevel == null ? -1 : n.batteryLevel;
    tr.dataset.pos = n.latitude != null ? '1' : '0';
    $('.c-name', tr).textContent = n.name;
    $('.c-id', tr).textContent = n.id;
    $('.c-hops', tr).textContent = hopsText(n);
    $('.c-snr', tr).textContent = snrText(n);
    const heard = $('.c-heard', tr);
    heard.dataset.ago = n.lastHeard ? n.lastHeard * 1000 : 0;
    heard.textContent = ago(Number(heard.dataset.ago));
    $('.c-hw', tr).textContent = hwText(n);
    $('.c-role', tr).textContent = roleText(n);
    $('.c-batt', tr).textContent = battText(n);
    $('.c-pos', tr).textContent = posText(n);
    tr.classList.toggle('self', n.id === ME);
    tr.classList.toggle('has-pos', n.latitude != null);
  }

  function upsertRow(n) {
    let tr = tbody.querySelector('tr[data-id="' + CSS.escape(n.id) + '"]');
    if (!tr) {
      tr = rowTpl.content.firstElementChild.cloneNode(true);
      if (n.id === ME) $('.c-act', tr).textContent = '';
      tbody.append(tr);
    }
    renderRow(tr, n);
    filterRow(tr);
  }

  const NUMERIC = new Set(['hops', 'snr', 'heard', 'batt', 'pos']);
  function applySort() {
    const key = sortKey === 'name' ? 'sname' : sortKey;
    const rows = $$('tr', tbody);
    rows.sort((a, b) => {
      const x = a.dataset[key] ?? '';
      const y = b.dataset[key] ?? '';
      const c = NUMERIC.has(sortKey) ? Number(x) - Number(y) : String(x).localeCompare(String(y));
      return c * sortDir;
    });
    rows.forEach(r => tbody.append(r));
  }
  let sortQueued = false;
  function queueSort() {
    if (sortQueued) return;
    sortQueued = true;
    requestAnimationFrame(() => { sortQueued = false; applySort(); });
  }

  $$('#nodes th[data-sort]').forEach(th => th.addEventListener('click', () => {
    const key = th.dataset.sort;
    if (key === sortKey) sortDir = -sortDir;
    else { sortKey = key; sortDir = NUMERIC.has(key) && key !== 'hops' ? -1 : 1; }
    $$('#nodes th').forEach(h => h.classList.remove('sorted', 'asc', 'desc'));
    th.classList.add('sorted', sortDir > 0 ? 'asc' : 'desc');
    applySort();
  }));

  const filterInput = $('#filter');
  const onlyPos = $('#only-pos');
  const only24h = $('#only-24h');
  function filterRow(tr) {
    const q = filterInput.value.trim().toLowerCase();
    const show = (!q || tr.dataset.name.includes(q))
      && (!onlyPos.checked || tr.dataset.pos === '1')
      && (!only24h.checked || nowS() - Number(tr.dataset.heard) < 86400);
    tr.hidden = !show;
  }
  const filterAll = () => $$('tr', tbody).forEach(filterRow);
  [filterInput, onlyPos, only24h].forEach(i => i.addEventListener('input', filterAll));

  tbody.addEventListener('click', e => {
    const tr = e.target.closest('tr');
    if (!tr) return;
    if (e.target.closest('button.dm')) {
      showTab('all');
      setDest('node:' + tr.dataset.id);
      $('#text').focus();
      return;
    }
    if (e.target.closest('button.trace')) {
      traceroute(tr.dataset.id);
      return;
    }
    const m = markers.get(tr.dataset.id);
    if (m) {
      map.setView(m.getLatLng(), Math.max(map.getZoom(), 12));
      m.openPopup();
      $('#map').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    }
  });

  // ---------- header ----------
  function updateHeader() {
    const cutoff = nowS() - RECENT_S;
    let recent = 0;
    nodes.forEach(n => { if (n.id !== ME && n.lastHeard >= cutoff) recent++; });
    $('#node-count').textContent = nodes.size;
    $('#recent-count').textContent = recent;
    const me = nodes.get(ME);
    if (me && me.channelUtilization != null) $('#chutil').textContent = me.channelUtilization.toFixed(1) + '%';
  }

  function setStatus(s) {
    const conn = $('#conn');
    conn.classList.toggle('on', !!s.ready);
    conn.classList.toggle('off', !s.ready);
    conn.textContent = s.ready ? 'connected' : s.connected ? 'loading…' : 'node disconnected';
  }

  // ---------- messages ----------
  const list = $('#messages');
  const msgTpl = $('#msg-tpl');
  let activeTab = 'all';

  function tabMatches(li) {
    if (activeTab === 'all') return true;
    if (activeTab === 'dm') return li.dataset.kind === 'dm';
    return li.dataset.kind === 'ch' && 'ch:' + li.dataset.channel === activeTab;
  }
  function applyTab() { $$('.msg', list).forEach(li => { li.hidden = !tabMatches(li); }); }
  // The Status tab swaps the message list and compose box for the status list and traceroute box.
  function showTab(tab) {
    activeTab = tab;
    $$('#tabs button').forEach(x => x.classList.toggle('active', x.dataset.tab === tab));
    const status = tab === 'status';
    list.hidden = status;
    $('#compose').hidden = status;
    $('#status-view').hidden = !status;
    if (status) { statusList.scrollTop = statusList.scrollHeight; return; }
    applyTab();
    list.scrollTop = list.scrollHeight;
  }
  $$('#tabs button').forEach(b => b.addEventListener('click', () => showTab(b.dataset.tab)));

  // Delivery status of messages we sent. Channel messages can only be "relayed" (another node rebroadcast
  // them); only DMs can be "delivered" (the recipient's node acknowledged them).
  const DELIVERY = {
    sending: ['sending…', 'Waiting to hear from the radio'],
    relayed: ['✓ relayed', 'Another node rebroadcast it, so it got out onto the mesh. Nobody confirms reading channel messages.'],
    relayedDm: ['✓ relayed, waiting for delivery…', 'Another node passed it along; waiting for the recipient to confirm'],
    delivered: ['✓✓ delivered', "The recipient's node confirmed it arrived"],
    failed: ['✗ failed', 'The radio gave up'],
    unconfirmed: ['? no confirmation', 'The radio never reported back (perhaps the connection dropped)'],
  };
  function renderStatus(span, status, note, direct) {
    if (!span) return;
    span.dataset.status = status || '';
    if (note) span.dataset.note = note; else delete span.dataset.note;
    const entry = DELIVERY[status === 'relayed' && direct ? 'relayedDm' : status];
    if (!entry) { span.textContent = ''; span.removeAttribute('title'); return; }
    span.textContent = status === 'failed' && note ? '✗ ' + note : entry[0];
    span.title = entry[1];
  }
  $$('.msg .m-status', list).forEach(s =>
    renderStatus(s, s.dataset.status, s.dataset.note, s.closest('.msg').dataset.kind === 'dm'));
  function updateDelivery(d) {
    const li = list.querySelector('[data-key="' + CSS.escape(d.key) + '"]');
    if (li) renderStatus($('.m-status', li), d.status, d.note, li.dataset.kind === 'dm');
  }

  // Same wording as MessageFormats.signalText on the server.
  function signalText(v) {
    if (v.outgoing) return '';
    const parts = [];
    if (v.hops != null) parts.push(v.hops === 0 ? 'direct' : v.hops + (v.hops === 1 ? ' hop' : ' hops'));
    let lastLeg = v.hops != null && v.hops > 0 ? 'last leg ' : '';
    if (v.snr != null) { parts.push(lastLeg + 'SNR ' + v.snr.toFixed(1) + ' dB'); lastLeg = ''; }
    if (v.rssi != null) parts.push(lastLeg + 'RSSI ' + v.rssi + ' dBm');
    return parts.join(' · ');
  }

  function appendMessage(v) {
    const key = v.fromId + ':' + v.id;
    if (list.querySelector('[data-key="' + CSS.escape(key) + '"]')) return;
    const empty = $('.empty', list);
    if (empty) empty.remove();
    const nearBottom = list.scrollHeight - list.scrollTop - list.clientHeight < 60;
    const li = msgTpl.content.firstElementChild.cloneNode(true);
    li.dataset.key = key;
    li.dataset.kind = v.direct ? 'dm' : 'ch';
    li.dataset.channel = v.channel;
    li.dataset.from = v.fromId;
    li.dataset.to = v.toId;
    li.dataset.out = v.outgoing ? '1' : '0';
    if (v.outgoing) li.classList.add('out');
    $('.m-time', li).textContent = clock(v.time);
    $('.m-who', li).textContent = v.outgoing ? 'you → ' + v.toName : v.fromName + (v.direct ? ' → you' : '');
    $('.m-where', li).textContent = (v.direct ? (v.secure ? '🔒 DM' : 'DM') : v.channelName) + (v.viaMqtt ? ' · via MQTT' : '');
    $('.m-text', li).textContent = v.text;
    const signal = $('.m-signal', li);
    signal.textContent = signalText(v);
    signal.hidden = !signal.textContent;
    if (v.outgoing) renderStatus($('.m-status', li), v.delivery, v.deliveryNote, v.direct);
    li.hidden = !tabMatches(li);
    list.append(li);
    if (nearBottom || v.outgoing) list.scrollTop = list.scrollHeight;
  }

  list.addEventListener('click', e => {
    const li = e.target.closest('.msg');
    if (!li || window.getSelection().toString()) return; // don't hijack text selection
    if (li.dataset.out === '1') {
      setDest(li.dataset.kind === 'dm' ? 'node:' + li.dataset.to : 'ch:' + li.dataset.channel);
    } else {
      setDest('node:' + li.dataset.from); // reply privately, even to a channel message
    }
    $('#text').focus();
  });

  // ---------- compose ----------
  const destInput = $('#dest-input');
  const destList = $('#dest-list');
  const chip = $('#dest-chip');
  const textInput = $('#text');
  const counter = $('#counter');
  const sendBtn = $('#send');
  const errorBox = $('#send-error');
  const channelNames = new Map($$('#tabs button[data-tab^="ch:"]').map(b => [b.dataset.tab, b.textContent]));
  const defaultDest = channelNames.has('ch:0') ? 'ch:0' : (channelNames.keys().next().value || 'ch:0');
  let dest = defaultDest;

  function setDest(d) {
    dest = d;
    errorBox.textContent = '';
    chip.classList.remove('public', 'private', 'notprivate');
    const label = $('#dest-label');
    if (d.startsWith('ch:')) {
      chip.classList.add('public');
      label.textContent = 'To: ' + (channelNames.get(d) || (d === 'ch:0' ? 'primary channel' : d)) + ' (public, everyone on the mesh can read this)';
    } else {
      const id = d.slice(5);
      const n = nodes.get(id);
      const name = n ? n.name : id;
      if (n && n.hasPublicKey) {
        chip.classList.add('private');
        label.textContent = 'To: ' + name + ' ' + id + ' (private)';
      } else {
        chip.classList.add('notprivate');
        label.textContent = 'To: ' + name + ' ' + id + ' (DM, not private: no key for this node)';
      }
    }
  }
  $('#dest-clear').addEventListener('click', () => setDest(defaultDest));

  destInput.addEventListener('change', () => {
    const v = destInput.value.trim();
    const opt = $$('option', destList).find(o => o.value === v);
    if (opt) setDest(opt.dataset.dest);
    else if (/^!?[0-9a-f]{8}$/i.test(v)) setDest('node:!' + v.replace('!', '').toLowerCase());
    else if (v) { errorBox.textContent = 'Pick a channel or node from the list'; return; }
    destInput.value = '';
  });

  function upsertOption(n) {
    if (n.id === ME) return;
    const value = n.name + ' ' + n.id + (n.hasPublicKey ? '' : ' (not private)');
    let opt = destList.querySelector('option[data-dest="node:' + CSS.escape(n.id) + '"]');
    if (!opt) {
      opt = document.createElement('option');
      opt.dataset.dest = 'node:' + n.id;
      destList.append(opt);
    }
    opt.value = value;
  }

  const encoder = new TextEncoder();
  function updateCounter() {
    const bytes = encoder.encode(textInput.value.trim()).length;
    counter.textContent = bytes + ' / ' + MAX_BYTES + ' bytes';
    counter.classList.toggle('over', bytes > MAX_BYTES);
    sendBtn.disabled = bytes === 0 || bytes > MAX_BYTES;
  }
  textInput.addEventListener('input', updateCounter);

  $('#compose').addEventListener('submit', async e => {
    e.preventDefault();
    const text = textInput.value.trim();
    if (!text) return;
    sendBtn.disabled = true;
    errorBox.textContent = '';
    try {
      const res = await fetch('/send', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ to: dest, text }),
      });
      if (res.ok) {
        textInput.value = '';
      } else {
        errorBox.textContent = await res.text();
      }
    } catch (err) {
      errorBox.textContent = 'Could not reach the Pi: ' + err.message;
    }
    updateCounter();
  });

  // ---------- status tab ----------
  const statusList = $('#status-list');
  const kindBoxes = $$('.status-tools input[data-kind]');
  const KIND_LABEL = { mine: 'my node', mesh: 'node', trace: 'trace', conn: 'link' };
  const kindShown = k => kindBoxes.some(b => b.dataset.kind === k && b.checked);
  function appendStatus(e) {
    const empty = $('.empty', statusList);
    if (empty) empty.remove();
    const nearBottom = statusList.scrollHeight - statusList.scrollTop - statusList.clientHeight < 60;
    const li = el('li', null, 'st st-' + e.kind);
    li.dataset.kind = e.kind;
    const head = el('div', null, 'st-head');
    head.append(el('time', clock(e.time), 'm-time'), el('span', KIND_LABEL[e.kind] || e.kind, 'st-kind'));
    if (e.nodeName) {
      const who = el('span', e.nodeName, 'm-who');
      if (e.nodeId) who.title = e.nodeId;
      head.append(who);
    }
    head.append(el('span', e.what, 'st-what'));
    if (e.signal) head.append(el('span', e.signal, 'm-signal'));
    li.append(head, el('div', e.text, 'st-text'));
    li.hidden = !kindShown(e.kind);
    statusList.append(li);
    while (statusList.children.length > 500) statusList.firstElementChild.remove();
    if (nearBottom) statusList.scrollTop = statusList.scrollHeight;
  }
  kindBoxes.forEach(b => b.addEventListener('change', () => {
    $$('.st', statusList).forEach(li => { li.hidden = !kindShown(li.dataset.kind); });
  }));
  async function loadStatus() {
    try {
      const res = await fetch('/api/status-log');
      if (res.ok) (await res.json()).forEach(appendStatus);
    } catch (err) { /* the live stream still brings new lines */ }
  }

  const traceInput = $('#trace-input');
  const traceError = $('#trace-error');
  async function traceroute(id) {
    showTab('status');
    traceError.textContent = '';
    try {
      const res = await fetch('/traceroute', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ to: id }),
      });
      if (!res.ok) traceError.textContent = await res.text();
    } catch (err) {
      traceError.textContent = 'Could not reach the Pi: ' + err.message;
    }
  }
  $('#trace-form').addEventListener('submit', e => {
    e.preventDefault();
    const m = traceInput.value.match(/!?([0-9a-f]{8})\b/i);
    if (!m) { traceError.textContent = 'Pick a node from the list or type its !id'; return; }
    traceInput.value = '';
    traceroute('!' + m[1].toLowerCase());
  });

  // ---------- live updates ----------
  function connectEvents() {
    const es = new EventSource('/events');
    es.addEventListener('node', e => {
      const n = JSON.parse(e.data);
      nodes.set(n.id, n);
      upsertMarker(n);
      upsertRow(n);
      upsertOption(n);
      queueSort();
      updateHeader();
    });
    es.addEventListener('msg', e => appendMessage(JSON.parse(e.data)));
    es.addEventListener('delivery', e => updateDelivery(JSON.parse(e.data)));
    es.addEventListener('status', e => setStatus(JSON.parse(e.data)));
    es.addEventListener('diag', e => appendStatus(JSON.parse(e.data)));
    es.onerror = () => {
      const conn = $('#conn');
      conn.classList.add('off');
      conn.classList.remove('on');
      conn.textContent = 'page offline, retrying…';
    };
    es.onopen = () => {
      const conn = $('#conn');
      if (conn.textContent.startsWith('page offline')) location.reload(); // catch up on what we missed
    };
  }

  // ---------- start ----------
  initialView(); // before adding layers: Leaflet can't style circles on a map that has no view yet
  nodes.forEach(upsertMarker);
  $$('tr', tbody).forEach(tr => { const n = nodes.get(tr.dataset.id); if (n) renderRow(tr, n); });
  applyTab();
  setDest(defaultDest);
  updateCounter();
  refreshTimes();
  list.scrollTop = list.scrollHeight;
  setInterval(() => {
    refreshTimes();
    updateHeader();
    nodes.forEach(upsertMarker); // recolor markers and circles as nodes age
    if (only24h.checked) filterAll();
  }, 30000);
  loadStatus().then(connectEvents); // load history first so live lines land after it
})();
