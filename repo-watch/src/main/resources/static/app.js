// "Seen" state lives in this browser: everything created or updated after the last
// "Mark all as seen" is highlighted. A first visit highlights the last 7 days.
const $ = (s) => document.querySelector(s);
const store = localStorage;
if (!store.seenAt) store.seenAt = new Date(Date.now() - 7 * 864e5).toISOString();

const filters = { type: '', state: 'open' };
const relative = new Intl.RelativeTimeFormat('en', { numeric: 'auto' });

function ago(iso) {
  let value = (new Date(iso) - Date.now()) / 1000;
  for (const [unit, size] of [['second', 60], ['minute', 60], ['hour', 24], ['day', 30], ['month', 12]]) {
    if (Math.abs(value) < size) return relative.format(Math.round(value), unit);
    value /= size;
  }
  return relative.format(Math.round(value), 'year');
}

function formatTimes(root) {
  for (const t of root.querySelectorAll('time[datetime]')) {
    t.textContent = ago(t.dateTime);
    t.title = new Date(t.dateTime).toLocaleString();
  }
}

// GitHub timestamps have no milliseconds, so compare as dates and not as strings.
const after = (a, b) => Date.parse(a) > Date.parse(b);
const freshness = (li) =>
  after(li.dataset.created, store.seenAt) ? 'new' : after(li.dataset.updated, store.seenAt) ? 'updated' : '';

function apply() {
  const q = $('#q').value.trim().toLowerCase();
  const repo = $('#repo')?.value ?? '';
  const list = $('.items');
  const key = $('#sort').value;
  const items = [...list.children].sort((a, b) => Date.parse(b.dataset[key]) - Date.parse(a.dataset[key]));
  let shown = 0, bots = 0, unseen = 0;
  for (const li of items) {
    list.append(li);
    const d = li.dataset;
    const fresh = freshness(li);
    li.querySelector('.fresh').textContent = fresh;
    li.classList.toggle('is-new', fresh === 'new');
    li.classList.toggle('is-updated', fresh === 'updated');
    if (d.bot === 'true') bots++;
    else if (fresh === 'new' && d.state === 'open') unseen++;
    const visible =
      (!filters.type || d.type === filters.type) &&
      d.state === filters.state &&
      (!repo || d.repo === repo) &&
      ($('#bots').checked || d.bot !== 'true') &&
      (!$('#unseen').checked || fresh) &&
      (!q || (li.querySelector('.main').textContent).toLowerCase().includes(q));
    li.hidden = !visible;
    if (visible) shown++;
  }
  $('#count').textContent = shown + ' shown';
  $('#botcount').textContent = '(' + bots + ')';
  $('#empty').hidden = shown > 0;
  document.title = (unseen ? '(' + unseen + ') ' : '') + 'Repo Watch';
}

// Desktop notification for items opened since the page last looked (bots excluded).
function announce() {
  if (!('Notification' in window) || Notification.permission !== 'granted') return;
  const since = store.notifiedAt || store.seenAt;
  const opened = [...document.querySelectorAll('.item[data-bot="false"][data-state="open"]')]
    .filter((li) => after(li.dataset.created, since));
  for (const li of opened) {
    const title = li.querySelector('.title');
    new Notification(li.dataset.key, { body: title.textContent, tag: li.dataset.key })
      .onclick = () => window.open(title.href, '_blank', 'noopener');
    if (after(li.dataset.created, store.notifiedAt || since)) store.notifiedAt = li.dataset.created;
  }
}

async function reload() {
  const response = await fetch('/board').catch(() => null);
  // An expired SSO session answers with a login page, which must not replace the list.
  if (!response?.ok || response.redirected) return;
  $('#board').outerHTML = await response.text();
  formatTimes($('#board'));
  apply();
  announce();
}

async function showDetail(url) {
  const body = $('#detail-body');
  body.textContent = 'Loading…';
  $('#detail').showModal();
  const response = await fetch(url).catch(() => null);
  if (!response?.ok || response.redirected) {
    body.textContent = 'Could not load details. Reload the page or open it on GitHub.';
    return;
  }
  body.innerHTML = await response.text();
  for (const a of body.querySelectorAll('a[href]')) {
    a.target = '_blank';
    a.rel = 'noopener';
  }
  formatTimes(body);
  $('#detail').scrollTop = 0;
}

document.addEventListener('click', (event) => {
  const title = event.target.closest('a[data-detail]');
  // Ctrl/middle click keeps the normal link behaviour and goes to GitHub.
  if (title && !(event.ctrlKey || event.metaKey || event.shiftKey)) {
    event.preventDefault();
    showDetail(title.dataset.detail);
    return;
  }
  const button = event.target.closest('[data-filter] button');
  if (button) {
    const group = button.parentElement;
    filters[group.dataset.filter] = button.value;
    for (const b of group.children) b.setAttribute('aria-pressed', b === button);
    apply();
  }
  if (event.target === $('#detail')) $('#detail').close(); // backdrop
});

for (const id of ['#q', '#repo', '#sort', '#unseen']) $(id)?.addEventListener('input', apply);
$('#bots').checked = store.showBots === 'true';
$('#bots').addEventListener('input', (e) => {
  store.showBots = e.target.checked;
  apply();
});
$('#seen').addEventListener('click', () => {
  store.seenAt = new Date().toISOString();
  apply();
});
if ('Notification' in window && Notification.permission === 'default') {
  $('#notify').hidden = false;
  $('#notify').addEventListener('click', async () => {
    if ((await Notification.requestPermission()) !== 'default') $('#notify').hidden = true;
  });
}

formatTimes(document);
apply();
announce();
setInterval(reload, 60_000);
