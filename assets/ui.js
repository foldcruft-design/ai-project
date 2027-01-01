'use strict';
const $ = (id) => document.getElementById(id);
const paths = {
  folder: 'M2 7V5a1 1 0 0 1 1-1h6l3 3h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2Z',
  down: 'm6 9 6 6 6-6',
  angle: 'M6 18 18 6M7 6h11v11',
  plus: 'M4 12h16M12 4v16',
  settings:
    'M3 7h3m5 0h10M3 17h10m5 0h3M11 7a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0M18 17a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0',
  code: 'm7 6-6 6 6 6m10-12 6 6-6 6M14 3l-4 18',
  bug: 'M7 8h10v8a5 5 0 0 1-10 0ZM9 8V6a3 3 0 1 1 6 0v2M3 13h4m10 0h4M4 6l3 3m10 0 3-3M4 20l3-3m10 0 3 3m-8-4v4',
  check: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M8 12l3 3 5-6',
  slate: 'M2 17 10 3h4L6 17ZM10 21 18 7h4l-8 14Z',
  edit: 'M12 4H5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-7M10 14v-3L19 2l3 3-9 9Z',
  up: 'M12 20V4m-7 7 7-7 7 7',
  file: 'M5 2h9l5 5v15H5ZM14 2v6h5M9 13h6m-6 4h4',
  undo: 'M3 5v6h6M3 11a9 9 0 1 1 3 8M12 8v5l3 2',
  play: 'M7 4v16l13-8Z',
  trash: 'M3 6h18M9 6V3h6v3m-10 0 1 15h12l1-15M10 10v7m4-7v7',
  power: 'M12 2v10M6 5a9 9 0 1 0 12 0',
  enter: 'M20 5v10H4m5 5-5-5 5-5',
  terminal: 'M4 3h16q2 0 2 2v14q0 2-2 2H4q-2 0-2-2V5q0-2 2-2ZM6 8l4 4-4 4m7 0h5',
  x: 'M5 5l14 14m0-14L5 19',
  save: 'M12 2v13m-5-5 5 5 5-5M4 16v5h16v-5',
  stop: 'M6 6h12v12H6Z',
};
function icon(key) {
  const el = document.createElement('i');
  el.dataset.icon = key;
  el.innerHTML =
    '<svg viewBox="0 0 24 24"><path d="' +
    paths[key] +
    '"' +
    (key === 'slate' ? ' fill="currentColor" stroke="none"' : '') +
    '/></svg>';
  return el;
}
document.querySelectorAll('i').forEach((el) => el.replaceWith(icon(el.dataset.icon)));
// Draw a single brushed-metal loop from cross sections of a twisted ribbon.
function draw() {
  const ctx = document.querySelector('canvas').getContext('2d');
  ctx.translate(420, 232);
  ctx.rotate(-0.27);
  for (let j = 0; j < 2; j++)
    for (let i = 0; i < 120; i++) {
      const k = i / 119 - 0.5;
      ctx.beginPath();
      for (let n = 0; n <= 360; n++) {
        const a = (n / 360 + j) * Math.PI;
        const r = 1 + k * 0.59 * Math.cos(3 * a + 0.8);
        const x = 276 * Math.cos(a) * r + 33 * Math.sin(2 * a);
        const y = 122 * Math.sin(2 * a) + k * 135 * Math.cos(a + 0.6);
        ctx.lineTo(x, y);
      }
      const g = ctx.createLinearGradient(-300, 0, 290, 0);
      [65, 175, 44, 236, 107, 48, 214, 99].forEach((v, t) => {
        const l = Math.round(v * (0.68 + 0.3 * Math.cos(k * 5 + t)) + (i % 3) * 15);
        g.addColorStop(t / 7, 'rgb(' + l + ',' + (l + 2) + ',' + (l + 5) + ')');
      });
      ctx.strokeStyle = g;
      ctx.lineWidth = 1.35;
      ctx.stroke();
    }
}
draw();
function node(tag, text, cls) {
  const el = document.createElement(tag);
  if (text != null) el.textContent = text;
  if (cls) el.className = cls;
  return el;
}
const sheet = $('sheet'),
  body = $('body');
let timer;
function note(message) {
  clearTimeout(timer);
  if (sheet.open) {
    let p = $('problem');
    if (!p) {
      p = node('p', null, 'danger');
      p.id = 'problem';
      body.prepend(p);
    }
    p.textContent = message;
    return;
  }
  $('notice').textContent = message;
  $('notice').hidden = false;
  timer = setTimeout(() => ($('notice').hidden = true), 3600);
}
function modal(title) {
  body.replaceChildren();
  sheet.querySelector('h2').textContent = title;
  if (!sheet.open) sheet.showModal();
  sheet.scrollTop = 0;
}
function btn(text, fn, symbol, cls = 'item', parent = body) {
  const b = node('button', null, cls);
  if (symbol) b.append(icon(symbol));
  b.append(node('span', text));
  b.onclick = fn;
  parent.append(b);
  return b;
}
function field(name, value = '', type = 'text') {
  const label = node('label', name),
    input = node('input');
  input.type = type;
  input.value = value;
  input.autocapitalize = 'off';
  input.spellcheck = false;
  input.autocomplete = 'off';
  label.append(input);
  body.append(label);
  return input;
}
function select(name, values, value) {
  const label = node('label', name),
    el = node('select');
  for (const item of values) el.add(new Option(item, item));
  el.value = value;
  label.append(el);
  body.append(label);
  return el;
}
function confirmAction(title, text, label, fn) {
  modal(title);
  body.append(node('p', text));
  btn(
    label,
    () => {
      sheet.close();
      fn();
    },
    null,
    'white',
  );
}
$('close').onclick = () => sheet.close();
function showTab(name) {
  for (const b of document.querySelectorAll('[data-tab]')) {
    b.classList.toggle('active', name === b.dataset.tab);
    $(b.dataset.tab).hidden = name !== b.dataset.tab;
  }
  if (name === 'editor') lines();
  if (name === 'shell') $('output').scrollTop = $('output').scrollHeight;
}
document.querySelectorAll('[data-tab]').forEach((b) => (b.onclick = () => showTab(b.dataset.tab)));
function back() {
  if (sheet.open) {
    sheet.close();
    return true;
  }
  if ($('chat').hidden) {
    showTab('chat');
    return true;
  }
  return false;
}
