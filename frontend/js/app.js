import { api, auth, serverNow, onLimit } from './api.js';
import { watchEvent } from './live.js';
import { renderSeatMap } from './seatmap.js';

/* ------------------------------------------------------------------ helpers */

const $ = (selector, root = document) => root.querySelector(selector);

/** Tiny DOM builder. Text is always set as text, never as HTML, so event names cannot inject markup. */
function h(tag, attrs = {}, ...kids) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === null || value === undefined || value === false) continue;
    if (key === 'class') node.className = value;
    else if (key === 'text') node.textContent = value;
    else if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else node.setAttribute(key, value === true ? '' : value);
  }
  for (const kid of kids.flat()) {
    if (kid === null || kid === undefined || kid === false) continue;
    node.append(kid.nodeType ? kid : document.createTextNode(String(kid)));
  }
  return node;
}

const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 });
const money = (value) => inr.format(Number(value));
const longDate = new Intl.DateTimeFormat('en-IN', { weekday: 'long', day: 'numeric', month: 'long', hour: 'numeric', minute: '2-digit' });
const monthShort = new Intl.DateTimeFormat('en-IN', { month: 'short' });

function countdownText(expiresAt) {
  const ms = new Date(expiresAt).getTime() - serverNow();
  if (ms <= 0) return '0:00';
  const total = Math.ceil(ms / 1000);
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`;
}
const msLeft = (expiresAt) => new Date(expiresAt).getTime() - serverNow();

function toast(message, kind = 'success') {
  const node = h('div', { class: `toast ${kind}`, text: message });
  $('#toasts').append(node);
  setTimeout(() => node.remove(), kind === 'error' ? 6500 : 4500);
}

/* -------------------------------------------------------------------- state */

const state = { user: null };
let navId = 0;          // lets slow responses notice that the user has already moved on
let teardown = [];      // cleanup functions of the current screen (sockets, timers)

const main = $('#main');
function mount(...nodes) { main.replaceChildren(...nodes.filter(Boolean)); }
function onLeave(fn) { teardown.push(fn); }

function messageScreen(title, text, action) {
  mount(h('div', { class: 'empty' }, h('h2', { class: 'section-title', style: 'margin:0', text: title }), h('p', { text }), action));
}

/* ---------------------------------------------------------------------- nav */

function renderNav() {
  const hash = location.hash || '#/';
  const current = hash.startsWith('#/tickets') ? 'tickets' : hash.startsWith('#/admin') ? 'admin' : 'events';
  const link = (href, text, name) => h('a', { href, 'aria-current': current === name ? 'page' : null, text });
  $('#nav').replaceChildren(...[
    link('#/', 'Events', 'events'),
    state.user ? link('#/tickets', 'My tickets', 'tickets') : null,
    state.user && state.user.role === 'ADMIN' ? link('#/admin', 'Admin', 'admin') : null,
    state.user
      ? h('span', { class: 'who', text: state.user.name })
      : null,
    state.user
      ? h('button', { type: 'button', onclick: logout, text: 'Log out' })
      : h('button', { type: 'button', class: 'login', onclick: () => openAuth(), text: 'Log in' }),
  ].filter(Boolean));
}

async function logout() {
  // Ask the server to revoke this token (best effort: if it is unreachable or the token already
  // expired we still log out locally).
  try { await api.post('/api/auth/logout'); } catch { /* ignore */ }
  auth.set(null);
  state.user = null;
  toast('You are logged out.', 'info');
  renderNav();
  route();
}

window.addEventListener('showseat:logout', () => {
  state.user = null;
  toast('Your session ended. Log in again to continue.', 'error');
  renderNav();
  route();
});

/* --------------------------------------------------------------- auth dialog */

const authDialog = $('#auth');
const authForm = $('#auth-form');
let authMode = 'login';
let afterAuth = null;

function setAuthMode(mode) {
  authMode = mode;
  const register = mode === 'register';
  $('#tab-login').setAttribute('aria-selected', String(!register));
  $('#tab-register').setAttribute('aria-selected', String(register));
  $('#auth-title').textContent = register ? 'Create account' : 'Log in';
  $('#auth-submit').textContent = register ? 'Create account' : 'Log in';
  $('#f-name').hidden = !register;
  $('#pw-hint').hidden = !register;
  $('#auth-demo').hidden = register;
  authForm.elements.password.autocomplete = register ? 'new-password' : 'current-password';
  $('#auth-error').textContent = '';
}

function openAuth(mode = 'login', then = null) {
  afterAuth = then;
  authForm.reset();
  setAuthMode(mode);
  authDialog.showModal();
  authForm.elements.email.focus();
}

$('#tab-login').addEventListener('click', () => setAuthMode('login'));
$('#tab-register').addEventListener('click', () => setAuthMode('register'));
$('#auth-fill').addEventListener('click', () => {
  authForm.elements.email.value = 'demo@showseat.dev';
  authForm.elements.password.value = 'Demo@1234';
});
document.querySelectorAll('dialog [data-close]').forEach((btn) =>
  btn.addEventListener('click', () => btn.closest('dialog').close()));

authForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const form = authForm.elements;
  const error = $('#auth-error');
  error.textContent = '';
  if (!form.email.value.trim() || !form.password.value) {
    error.textContent = 'Enter your email and password.';
    return;
  }
  const submit = $('#auth-submit');
  submit.disabled = true;
  try {
    const body = authMode === 'register'
      ? { name: form.name.value.trim(), email: form.email.value.trim(), password: form.password.value }
      : { email: form.email.value.trim(), password: form.password.value };
    const result = await api.post(authMode === 'register' ? '/api/auth/register' : '/api/auth/login', body);
    auth.set(result.token);
    state.user = result.user;
    authDialog.close();
    renderNav();
    toast(`Welcome, ${result.user.name}.`);
    const next = afterAuth;
    afterAuth = null;
    if (next) next(); else route();
  } catch (e) {
    const fields = e.data && e.data.fieldErrors;
    error.textContent = fields ? Object.values(fields)[0] : e.status === 429
      ? `Too many attempts. Try again in ${e.retryAfter || 10} seconds.` : e.message;
  } finally {
    submit.disabled = false;
  }
});

/* ------------------------------------------------------------------- router */

function route() {
  teardown.forEach((fn) => { try { fn(); } catch { /* ignore */ } });
  teardown = [];
  const id = ++navId;
  renderNav();
  const hash = location.hash || '#/';
  const eventMatch = hash.match(/^#\/event\/(\d+)/);
  if (eventMatch) eventView(Number(eventMatch[1]), id);
  else if (hash.startsWith('#/tickets')) ticketsView(id);
  else if (hash.startsWith('#/admin')) adminView(id);
  else eventsView(id);
  main.focus({ preventScroll: true });
  window.scrollTo({ top: 0 });
}

window.addEventListener('hashchange', route);

/* ------------------------------------------------------------- events list */

async function eventsView(nav) {
  mount(
    h('div', { class: 'page-head' },
      h('h1', { class: 'page-title', text: 'Upcoming events' }),
      h('p', { class: 'page-lede', text: 'Pick an event, then choose seats on the live map. If someone else grabs a seat, you see it turn grey as it happens.' })),
    h('div', { class: 'skeleton' }));
  let events;
  try {
    events = await api.get('/api/events');
  } catch (e) {
    if (nav !== navId) return;
    messageScreen('We could not load events', e.message, h('button', { class: 'btn', type: 'button', onclick: route, text: 'Try again' }));
    return;
  }
  if (nav !== navId) return;

  const head = main.firstElementChild;
  if (!events.length) {
    mount(head, h('div', { class: 'empty' },
      h('p', { text: 'No upcoming events yet.' }),
      state.user && state.user.role === 'ADMIN'
        ? h('a', { class: 'btn primary', href: '#/admin', text: 'Add an event' })
        : h('p', { text: 'Check back soon. Admins can add events from the Admin page.' })));
    return;
  }

  mount(head, h('ul', { class: 'stubs' }, events.map((ev) => {
    const when = new Date(ev.startsAt);
    const left = ev.availableSeats;
    const pct = ev.totalSeats ? Math.round((left / ev.totalSeats) * 100) : 0;
    return h('li', {},
      h('a', { class: 'stub', href: `#/event/${ev.id}` },
        h('div', { class: 'stub-date' },
          h('div', { class: 'stub-day', text: when.getDate() }),
          h('div', { class: 'stub-month', text: monthShort.format(when) })),
        h('div', { class: 'stub-body' },
          h('h2', { class: 'stub-title', text: ev.name }),
          h('p', { class: 'stub-meta', text: ev.venue }),
          h('p', { class: 'stub-meta', text: longDate.format(when) })),
        h('div', { class: 'stub-side' },
          h('div', { class: 'avail' },
            h('div', { class: `avail-bar${pct <= 15 ? ' low' : ''}` }, h('span', { style: `width:${pct}%` })),
            h('p', { class: 'avail-text' }, h('strong', { text: left }), ` of ${ev.totalSeats} seats left`)),
          h('span', { class: 'btn small', text: 'Choose seats' }))));
  })));
}

/* -------------------------------------------------------------- event page */

async function eventView(eventId, nav) {
  mount(h('div', { class: 'skeleton' }));

  let ev;
  let seatList;
  try {
    [ev, seatList] = await Promise.all([api.get(`/api/events/${eventId}`), api.get(`/api/events/${eventId}/seats`)]);
  } catch (e) {
    if (nav !== navId) return;
    messageScreen(e.status === 404 ? 'That event does not exist' : 'We could not load this event', e.message,
      h('a', { class: 'btn', href: '#/', text: 'Back to events' }));
    return;
  }
  if (nav !== navId) return;

  const seats = new Map(seatList.map((s) => [s.id, s]));
  const mine = new Map(); // seatId -> my booking for this event (HELD, PAID or CONFIRMED)
  const busy = new Set(); // seats with a request in flight

  async function loadMine() {
    mine.clear();
    if (!state.user) return;
    try {
      const list = await api.get('/api/bookings/me');
      list.filter((b) => b.eventId === eventId && ['HELD', 'PAID', 'CONFIRMED'].includes(b.status))
        .forEach((b) => mine.set(b.seatId, b));
    } catch { /* the map still works without it */ }
  }
  await loadMine();
  if (nav !== navId) return;

  const stateFor = (seat) => {
    const booking = mine.get(seat.id);
    if (booking && booking.status === 'HELD') return 'mine';
    if (booking) return 'owned';
    if (seat.status === 'AVAILABLE') return 'available';
    return seat.status === 'HELD' ? 'held' : 'sold';
  };

  /* ---- page skeleton */
  const liveBadge = h('span', { class: 'live', 'data-state': 'connecting', text: 'Connecting' });
  const availCount = h('strong');
  const mapHost = h('div', { class: 'map-scroll' });
  const legend = h('div', { class: 'legend' });
  const holdsList = h('ul', { class: 'holds' });
  const emptyNote = h('p', { class: 'panel-empty', text: 'No seats held yet. Click a seat to hold it for 5 minutes.' });
  const totalEl = h('strong', { text: money(0) });
  const totalRow = h('div', { class: 'total', hidden: true }, h('span', { text: 'Total' }), totalEl);
  const payBtn = h('button', { class: 'btn primary wide pay', type: 'button', disabled: true, text: 'Pay' });
  const limitEl = h('div', { class: 'limit', hidden: true });

  const panel = h('aside', { class: 'panel', 'aria-label': 'Your seats' },
    h('h2', { text: 'Your seats' }), holdsList, emptyNote,
    totalRow,
    payBtn,
    h('p', { class: 'panel-note', text: 'Click a held seat again to release it.' }),
    limitEl);

  mount(
    h('header', { class: 'event-head' },
      h('h1', { class: 'event-title', text: ev.name }),
      h('div', { class: 'event-meta' },
        h('span', { text: longDate.format(new Date(ev.startsAt)) }),
        h('span', { text: ev.venue }),
        h('span', {}, availCount, ' seats left'),
        liveBadge),
      ev.description ? h('p', { class: 'event-desc', text: ev.description }) : null),
    h('div', { class: 'booking-layout' },
      h('section', { class: 'hall', 'aria-label': 'Seat map' }, mapHost, legend),
      panel));

  /* ---- seat map */
  const mapCtl = renderSeatMap(mapHost, {
    seats: [...seats.values()],
    stateFor,
    formatPrice: money,
    onSeatClick: handleSeatClick,
  });
  onLeave(() => mapCtl.destroy());

  const swatch = (cls, text) => h('span', {}, h('i', { class: cls }), text);
  legend.replaceChildren(...[
    swatch('', `Available, ${money(mapCtl.prices[0])}`),
    mapCtl.hasTiers ? swatch('l-vip', `Premium, ${money(mapCtl.prices[mapCtl.prices.length - 1])}`) : null,
    swatch('l-held', 'Held by someone'),
    swatch('l-sold', 'Sold'),
    swatch('l-mine', 'Held for you'),
    swatch('l-owned', 'Booked by you'),
  ].filter(Boolean));

  function updateAvailability() {
    let free = 0;
    seats.forEach((s) => { if (s.status === 'AVAILABLE') free += 1; });
    availCount.textContent = free;
  }
  updateAvailability();

  /* ---- panel */
  const heldBookings = () => [...mine.values()]
    .filter((b) => b.status === 'HELD')
    .sort((a, b) => new Date(a.expiresAt) - new Date(b.expiresAt));

  function renderPanel() {
    const held = heldBookings();
    holdsList.replaceChildren(...held.map((b) => h('li', { class: 'hold' },
      h('span', { class: 'hold-seat', text: b.seatLabel }),
      h('span', { class: 'hold-info' },
        h('strong', { text: money(b.amount) }),
        h('span', {}, 'Held for ', h('span', { class: 'countdown', 'data-exp': b.expiresAt, 'data-id': b.id, text: countdownText(b.expiresAt) }))),
      h('button', { class: 'icon-btn', type: 'button', 'aria-label': `Release seat ${b.seatLabel}`, onclick: () => releaseHold(b), text: '×' }))));
    emptyNote.hidden = held.length > 0;
    totalRow.hidden = held.length === 0;
    const total = held.reduce((sum, b) => sum + Number(b.amount), 0);
    totalEl.textContent = money(total);
    payBtn.disabled = held.length === 0;
    payBtn.textContent = held.length ? `Pay ${money(total)}` : 'Pay';
  }

  function tick() {
    document.querySelectorAll('.countdown[data-exp]').forEach((node) => {
      const left = msLeft(node.dataset.exp);
      node.textContent = countdownText(node.dataset.exp);
      node.classList.toggle('urgent', left < 60000);
      if (left <= 0) {
        const booking = [...mine.values()].find((b) => String(b.id) === node.dataset.id);
        if (booking) expireLocally(booking);
      }
    });
  }
  const timer = setInterval(tick, 1000);
  onLeave(() => clearInterval(timer));

  function expireLocally(booking) {
    mine.delete(booking.seatId);
    const seat = seats.get(booking.seatId);
    if (seat && seat.status === 'HELD') seat.status = 'AVAILABLE';
    mapCtl.paint(booking.seatId);
    toast(`Your hold on ${booking.seatLabel} ended.`, 'info');
    renderPanel();
    updateAvailability();
  }

  const stopLimit = onLimit(({ remaining, limit }) => {
    const slots = Math.min(limit, 12);
    const used = Math.round(((limit - remaining) / limit) * slots);
    limitEl.hidden = false;
    limitEl.replaceChildren(
      h('span', { text: `Booking requests left: ${remaining} of ${limit}. They refill over time.` }),
      h('div', { class: 'limit-bar', 'aria-hidden': 'true' },
        Array.from({ length: slots }, (_, i) => h('i', { class: i < used ? 'used' : '' }))));
  });
  onLeave(stopLimit);

  /* ---- actions */
  async function handleSeatClick(seat) {
    if (!state.user) {
      openAuth('login', route);
      toast('Log in to hold a seat.', 'info');
      return;
    }
    const booking = mine.get(seat.id);
    if (booking && booking.status === 'HELD') { releaseHold(booking); return; }
    if (booking) return; // already booked by me
    if (seat.status !== 'AVAILABLE' || busy.has(seat.id)) return;

    busy.add(seat.id);
    mapCtl.setPending(seat.id, true);
    try {
      const created = await api.post(`/api/seats/${seat.id}/hold`);
      mine.set(seat.id, created);
      seat.status = 'HELD';
    } catch (e) {
      if (e.status === 409) {
        toast(`${e.message}. Pick another seat.`, 'error');
        resync();
      } else if (e.status === 429) {
        toast(`You are going too fast. Try again in ${e.retryAfter || 1} second${e.retryAfter === 1 ? '' : 's'}.`, 'error');
      } else if (e.status !== 401) {
        toast(e.message, 'error');
      }
    } finally {
      busy.delete(seat.id);
      mapCtl.setPending(seat.id, false);
      mapCtl.paint(seat.id);
      renderPanel();
      updateAvailability();
    }
  }

  async function releaseHold(booking) {
    // While our own request is in flight the live message about this seat is our doing, not an expiry.
    busy.add(booking.seatId);
    try {
      await api.del(`/api/bookings/${booking.id}`);
      mine.delete(booking.seatId);
      const seat = seats.get(booking.seatId);
      if (seat) seat.status = 'AVAILABLE';
    } catch (e) {
      if (e.status !== 401) toast(e.message, 'error');
      busy.delete(booking.seatId);
      resync();
      return;
    }
    busy.delete(booking.seatId);
    mapCtl.paint(booking.seatId);
    renderPanel();
    updateAvailability();
  }

  async function resync() {
    try {
      const fresh = await api.get(`/api/events/${eventId}/seats`);
      fresh.forEach((s) => { const local = seats.get(s.id); if (local) local.status = s.status; });
      await loadMine();
    } catch { return; }
    mapCtl.paintAll();
    renderPanel();
    updateAvailability();
  }

  /* ---- live updates from other people (and from the cleanup job) */
  function onLive(update) {
    const seat = seats.get(update.seatId);
    if (!seat || seat.status === update.status) return;
    const booking = mine.get(update.seatId);
    const myHold = booking && booking.status === 'HELD';
    seat.status = update.status;

    if (myHold && update.status === 'AVAILABLE' && !busy.has(update.seatId)) {
      mine.delete(update.seatId);
      toast(`Your hold on ${seat.label} ended.`, 'info');
      renderPanel();
    }
    mapCtl.paint(seat.id);
    if (!booking && !busy.has(seat.id)) mapCtl.flash(seat.id, update.status === 'AVAILABLE' ? 'free' : 'snap');
    updateAvailability();
  }

  const stopWatching = watchEvent(eventId, {
    onUpdate: onLive,
    onStatus: (status) => {
      liveBadge.dataset.state = status;
      liveBadge.textContent = status === 'live' ? 'Live' : status === 'offline' ? 'Reconnecting' : 'Connecting';
    },
    onResync: resync,
  });
  onLeave(stopWatching);

  const onVisible = () => { if (document.visibilityState === 'visible') resync(); };
  document.addEventListener('visibilitychange', onVisible);
  onLeave(() => document.removeEventListener('visibilitychange', onVisible));

  /* ---- payment */
  payBtn.addEventListener('click', () => {
    const held = heldBookings();
    if (!held.length) return;
    openPay(held, async (method, simulateFailure) => {
      const paid = [];
      try {
        for (const b of held) {
          await api.post(`/api/bookings/${b.id}/pay`, { method, simulateFailure });
          paid.push(b);
        }
      } catch (e) {
        await resync();
        if (paid.length) toast(`${paid.length} of ${held.length} seats were booked before the problem. Check My tickets.`, 'error');
        throw e;
      }
      toast(held.length === 1 ? 'Booked. Your ticket is ready.' : `Booked. Your ${held.length} tickets are ready.`);
      location.hash = '#/tickets';
    });
  });

  renderPanel();
}

/* -------------------------------------------------------------- pay dialog */

const payDialog = $('#pay');
const payForm = $('#pay-form');
let payHandler = null;

function openPay(held, handler) {
  payHandler = handler;
  payForm.reset();
  const total = held.reduce((sum, b) => sum + Number(b.amount), 0);
  $('#pay-summary').textContent = `${held.map((b) => b.seatLabel).join(', ')}: ${money(total)}`;
  $('#pay-submit').textContent = `Pay ${money(total)}`;
  $('#pay-error').textContent = '';
  payDialog.showModal();
}

payForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const submit = $('#pay-submit');
  const error = $('#pay-error');
  error.textContent = '';
  submit.disabled = true;
  try {
    await payHandler(payForm.elements.method.value, payForm.elements.fail.checked);
    payDialog.close();
  } catch (e) {
    error.textContent = e.status === 429
      ? `Too many payment attempts. Try again in ${e.retryAfter || 5} seconds.`
      : e.message;
  } finally {
    submit.disabled = false;
  }
});

/* ---------------------------------------------------------------- tickets */

async function ticketsView(nav) {
  if (!state.user) {
    messageScreen('Log in to see your tickets', 'Your held seats and booked tickets show up here.',
      h('button', { class: 'btn primary', type: 'button', onclick: () => openAuth('login', route), text: 'Log in' }));
    return;
  }
  mount(h('h1', { class: 'page-title', text: 'My tickets' }), h('div', { class: 'skeleton', style: 'margin-top:28px' }));
  let list;
  try {
    list = await api.get('/api/bookings/me');
  } catch (e) {
    if (nav !== navId) return;
    messageScreen('We could not load your tickets', e.message, h('button', { class: 'btn', type: 'button', onclick: route, text: 'Try again' }));
    return;
  }
  if (nav !== navId) return;

  const isLiveHold = (b) => b.status === 'HELD' && msLeft(b.expiresAt) > 0;
  const confirmed = list.filter((b) => b.status === 'CONFIRMED' || b.status === 'PAID');
  const holds = list.filter(isLiveHold);
  const past = list.filter((b) => b.status === 'EXPIRED' || (b.status === 'HELD' && !isLiveHold(b)));

  const parts = [h('h1', { class: 'page-title', text: 'My tickets' })];

  if (!list.length) {
    parts.push(h('div', { class: 'empty', style: 'margin-top:28px' },
      h('p', { text: 'You have no tickets yet.' }),
      h('a', { class: 'btn primary', href: '#/', text: 'Find an event' })));
  }

  if (confirmed.length) {
    parts.push(h('h2', { class: 'section-title', text: 'Booked' }),
      h('ul', { class: 'stubs' }, confirmed.map((b) => h('li', {},
        h('div', { class: 'stub' },
          h('div', { class: 'stub-date' }, h('div', { class: 'stub-seat', text: b.seatLabel }), h('div', { class: 'stub-month', text: 'Seat' })),
          h('div', { class: 'stub-body' },
            h('h3', { class: 'stub-title', text: b.eventName }),
            h('p', { class: 'stub-meta' }, h('span', { class: 'badge ok', text: 'Confirmed' }), ` ${money(b.amount)}`)),
          h('div', { class: 'stub-side' },
            h('div', { class: 'barcode', 'aria-hidden': 'true' }),
            h('p', { class: 'ticket-code', 'aria-label': `Ticket code ${b.ticketCode}`, text: b.ticketCode || '' })))))));
  }

  if (holds.length) {
    parts.push(h('h2', { class: 'section-title', text: 'Held, not paid yet' }),
      h('ul', { class: 'stubs' }, holds.map((b) => h('li', {},
        h('div', { class: 'stub' },
          h('div', { class: 'stub-date' }, h('div', { class: 'stub-seat', text: b.seatLabel }), h('div', { class: 'stub-month', text: 'Seat' })),
          h('div', { class: 'stub-body' },
            h('h3', { class: 'stub-title', text: b.eventName }),
            h('p', { class: 'stub-meta' }, 'Hold ends in ',
              h('span', { class: 'countdown', 'data-exp': b.expiresAt, text: countdownText(b.expiresAt) }))),
          h('div', { class: 'stub-side' },
            h('a', { class: 'btn primary small', href: `#/event/${b.eventId}`, text: 'Go to event and pay' }),
            h('button', {
              class: 'btn small', type: 'button', text: 'Release seat',
              onclick: async () => {
                try { await api.del(`/api/bookings/${b.id}`); toast(`Released ${b.seatLabel}.`, 'info'); route(); }
                catch (e) { toast(e.message, 'error'); }
              },
            })))))));
    const timer = setInterval(() => {
      document.querySelectorAll('.countdown[data-exp]').forEach((node) => { node.textContent = countdownText(node.dataset.exp); });
    }, 1000);
    onLeave(() => clearInterval(timer));
  }

  if (past.length) {
    parts.push(h('details', { class: 'past' },
      h('summary', { text: `Expired holds (${past.length})` }),
      h('ul', { class: 'past-list' }, past.map((b) => h('li', { text: `${b.eventName}, seat ${b.seatLabel}, ${money(b.amount)}` })))));
  }

  mount(...parts);
}

/* ------------------------------------------------------------------ admin */

async function adminView(nav) {
  if (!state.user || state.user.role !== 'ADMIN') {
    messageScreen('Admins only', 'Log in with an admin account to add or remove events.',
      state.user ? null : h('button', { class: 'btn primary', type: 'button', onclick: () => openAuth('login', route), text: 'Log in' }));
    return;
  }

  const defaultStart = new Date(Date.now() + 14 * 864e5);
  defaultStart.setMinutes(0, 0, 0);
  const localValue = new Date(defaultStart.getTime() - defaultStart.getTimezoneOffset() * 60000).toISOString().slice(0, 16);

  const field = (label, name, attrs = {}) => h('label', { class: 'field' }, h('span', { text: label }), h('input', { name, ...attrs }));
  const error = h('p', { class: 'form-error', role: 'alert' });
  const form = h('form', { novalidate: true },
    field('Event name', 'name', { type: 'text', required: true, maxlength: 150 }),
    field('Venue', 'venue', { type: 'text', required: true, maxlength: 150 }),
    h('label', { class: 'field' }, h('span', { text: 'Description (optional)' }), h('textarea', { name: 'description', rows: 2, maxlength: 1000 })),
    field('Starts at', 'startsAt', { type: 'datetime-local', required: true, value: localValue }),
    h('div', { class: 'two' },
      field('Rows (1 to 26)', 'rows', { type: 'number', min: 1, max: 26, value: 8, required: true }),
      field('Seats per row (1 to 30)', 'seatsPerRow', { type: 'number', min: 1, max: 30, value: 12, required: true })),
    h('div', { class: 'two' },
      field('Seat price (INR)', 'price', { type: 'number', min: 0, step: '0.01', value: 999, required: true }),
      field('Premium rows at the front', 'vipRows', { type: 'number', min: 0, value: 0 })),
    field('Premium seat price (INR)', 'vipPrice', { type: 'number', min: 0, step: '0.01' }),
    error,
    h('button', { class: 'btn primary wide', type: 'submit', text: 'Create event and seats' }));

  const listHost = h('ul', { class: 'admin-list' });

  async function loadList() {
    try {
      const events = await api.get('/api/events');
      if (nav !== navId) return;
      listHost.replaceChildren(...(events.length ? events.map((ev) => h('li', {},
        h('span', {}, h('strong', { text: ev.name }), h('small', { text: `${longDate.format(new Date(ev.startsAt))}, ${ev.totalSeats} seats` })),
        h('span', { style: 'display:flex; gap:8px' },
          h('a', { class: 'btn small', href: `#/event/${ev.id}`, text: 'Open' }),
          h('button', {
            class: 'btn small danger', type: 'button', text: 'Delete',
            onclick: async () => {
              if (!window.confirm(`Delete "${ev.name}" and all its seats?`)) return;
              try { await api.del(`/api/events/${ev.id}`); toast('Event deleted.', 'info'); loadList(); }
              catch (e) { toast(e.message, 'error'); }
            },
          })))) : [h('li', { text: 'No upcoming events.' })]));
    } catch (e) { toast(e.message, 'error'); }
  }

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    error.textContent = '';
    const data = new FormData(form);
    const startsAt = new Date(data.get('startsAt'));
    if (Number.isNaN(startsAt.getTime())) {
      error.textContent = 'Enter a start date and time.';
      return;
    }
    const body = {
      name: data.get('name').trim(),
      venue: data.get('venue').trim(),
      description: data.get('description').trim() || null,
      startsAt: startsAt.toISOString(),
      rows: Number(data.get('rows')),
      seatsPerRow: Number(data.get('seatsPerRow')),
      price: Number(data.get('price')),
      vipRows: Number(data.get('vipRows') || 0),
      vipPrice: data.get('vipPrice') ? Number(data.get('vipPrice')) : null,
    };
    if (!body.name || !body.venue) {
      error.textContent = 'Enter an event name and a venue.';
      return;
    }
    try {
      const created = await api.post('/api/events', body);
      toast(`Created ${created.name} with ${created.totalSeats} seats.`);
      form.reset();
      loadList();
    } catch (e) {
      const fields = e.data && e.data.fieldErrors;
      error.textContent = fields ? Object.entries(fields).map(([k, v]) => `${k}: ${v}`).join('. ') : e.message;
    }
  });

  mount(
    h('div', { class: 'page-head' }, h('h1', { class: 'page-title', text: 'Admin' }),
      h('p', { class: 'page-lede', text: 'Creating an event also creates its seats, one per row and column.' })),
    h('div', { class: 'admin-grid' },
      h('section', { class: 'card' }, h('h2', { text: 'New event' }), form),
      h('section', { class: 'card' }, h('h2', { text: 'Upcoming events' }), listHost)));
  loadList();
}

/* --------------------------------------------------------------------- boot */

(async function boot() {
  if (auth.token) {
    try {
      state.user = await api.get('/api/auth/me');
    } catch {
      auth.set(null);
      state.user = null;
    }
  }
  route();
})();

