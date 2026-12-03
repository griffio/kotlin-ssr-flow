(() => {
  const endpoint = document.body.dataset.events;
  if (!endpoint || !window.EventSource) return;
  const status = document.getElementById('connection');
  const source = new EventSource(endpoint);
  source.onopen = () => { status.textContent = '● Live updates connected'; };
  source.onerror = () => { status.textContent = 'Reconnecting to live updates…'; };
  source.addEventListener('expired', () => {
    source.close();
    status.textContent = 'Session expired. Reload to reconnect.';
  });
  source.addEventListener('region', event => {
    const { target, html } = JSON.parse(event.data);
    // Only server-rendered, escaped fragments are accepted. No user HTML is rendered.
    const current = document.getElementById(target);
    const template = document.createElement('template');
    template.innerHTML = html;
    const replacement = template.content.firstElementChild;
    if (!current || !replacement || replacement.id !== target) return;
    if (current.outerHTML === replacement.outerHTML) return;
    // Forms live outside streaming regions. Preserve focus on story links when possible.
    const active = document.activeElement;
    const href = current.contains(active) && active.tagName === 'A' ? active.getAttribute('href') : null;
    current.replaceWith(replacement);
    if (href) {
      [...replacement.querySelectorAll('a')].find(a => a.getAttribute('href') === href)?.focus({ preventScroll: true });
    }
  });
  window.addEventListener('pagehide', () => source.close());
  window.addEventListener('pageshow', event => { if (event.persisted) window.location.reload(); });
})();
