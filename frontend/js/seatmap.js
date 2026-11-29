// Draws the seat map and repaints single seats when their state changes.
// It knows nothing about the network: app.js tells it what each seat's state is.

const STATE_TEXT = {
  available: 'available',
  held: 'held by someone else',
  sold: 'sold',
  mine: 'held for you',
  owned: 'booked by you',
};

function el(tag, className) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  return node;
}

export function renderSeatMap(host, { seats, stateFor, onSeatClick, formatPrice }) {
  const byId = new Map(seats.map((s) => [s.id, s]));
  const rows = new Map();
  seats.forEach((s) => {
    if (!rows.has(s.rowLabel)) rows.set(s.rowLabel, []);
    rows.get(s.rowLabel).push(s);
  });

  const prices = [...new Set(seats.map((s) => Number(s.price)))].sort((a, b) => a - b);
  const hasTiers = prices.length > 1;
  const perRow = Math.max(...[...rows.values()].map((r) => r.length));

  const stage = el('div', 'stage');
  stage.textContent = 'Stage';
  const map = el('div', 'map');
  map.setAttribute('role', 'group');
  map.setAttribute('aria-label', 'Seat map. Choose an available seat to hold it for 5 minutes.');

  const nodes = new Map();
  for (const [label, rowSeats] of rows) {
    const row = el('div', 'row');
    const left = el('span', 'row-label');
    left.textContent = label;
    left.setAttribute('aria-hidden', 'true');
    row.append(left);

    rowSeats.forEach((seat, i) => {
      const btn = el('button', 'seat');
      btn.type = 'button';
      btn.dataset.id = seat.id;
      // Rows bow around the stage: seats in the middle sit a little lower than seats at the ends.
      const x = rowSeats.length > 1 ? (i - (rowSeats.length - 1) / 2) / ((rowSeats.length - 1) / 2) : 0;
      btn.style.setProperty('--k', ((1 - x * x) * 0.45).toFixed(3));
      if (rowSeats.length >= 8 && i === Math.floor(rowSeats.length / 2)) btn.classList.add('aisle');
      if (hasTiers && Number(seat.price) > prices[0]) btn.dataset.tier = 'vip';
      nodes.set(seat.id, btn);
      row.append(btn);
    });

    const right = left.cloneNode(true);
    row.append(right);
    map.append(row);
  }

  const wrap = el('div', 'map-wrap');
  wrap.append(stage, map);
  host.replaceChildren(wrap);

  // Shown only when the map is wider than the screen.
  const hint = el('p', 'scroll-hint');
  hint.textContent = 'Scroll sideways to see every seat.';
  hint.hidden = true;
  host.insertAdjacentElement('afterend', hint);

  function paint(id) {
    const seat = byId.get(id);
    const btn = nodes.get(id);
    if (!seat || !btn) return;
    const state = stateFor(seat);
    const price = formatPrice(seat.price);
    btn.dataset.state = state;
    btn.setAttribute('aria-label', `Row ${seat.rowLabel}, seat ${seat.seatNumber}, ${price}, ${STATE_TEXT[state]}`);
    btn.title = state === 'available' ? `${seat.label}: ${price}` : `${seat.label}: ${STATE_TEXT[state]}`;
    btn.setAttribute('aria-pressed', state === 'mine' ? 'true' : 'false');
    btn.setAttribute('aria-disabled', state === 'held' || state === 'sold' || state === 'owned' ? 'true' : 'false');
  }

  function paintAll() {
    seats.forEach((s) => paint(s.id));
  }

  // Shrink or grow seats so a whole row fits. On very narrow screens seats stop shrinking at a
  // comfortable tap size and the map scrolls sideways instead (with a hint).
  function fit() {
    const narrow = host.clientWidth < 520;
    const gap = narrow ? 4 : 6;
    const labelColumns = narrow ? 1 : 2;
    const usable = host.clientWidth - labelColumns * (22 + gap) - (perRow - 1) * gap;
    const size = Math.max(22, Math.min(40, Math.floor(usable / (perRow + 0.7))));
    map.style.setProperty('--seat', `${size}px`);
    map.style.setProperty('--gap', `${gap}px`);
    map.classList.toggle('narrow', narrow);
    hint.hidden = host.scrollWidth <= host.clientWidth + 1;
  }
  const observer = new ResizeObserver(fit);
  observer.observe(host);
  fit();

  map.addEventListener('click', (event) => {
    const btn = event.target.closest('.seat');
    if (btn) onSeatClick(byId.get(Number(btn.dataset.id)));
  });

  paintAll();

  return {
    prices,
    hasTiers,
    paint,
    paintAll,
    setPending(id, pending) {
      const btn = nodes.get(id);
      if (btn) btn.dataset.pending = pending ? 'true' : 'false';
    },
    // One-off animation that answers a live event: 'snap' when a seat is taken, 'free' when it opens up.
    flash(id, kind) {
      const btn = nodes.get(id);
      if (!btn) return;
      btn.classList.remove('snap', 'free');
      void btn.offsetWidth; // restart the animation if it is already running
      btn.classList.add(kind);
      btn.addEventListener('animationend', () => btn.classList.remove(kind), { once: true });
    },
    destroy() { observer.disconnect(); hint.remove(); },
  };
}
