(picking, targets, revealSelection) => {
  const rows = 'a[href],button,[role=button],tr,article,li,[role=row],[role=listitem]';
  const normalized = value => value.normalize('NFKC').replace(/\s+/gu, '').toLowerCase();
  const textOf = element => {
    const text = [
      element.getAttribute('aria-label') || '',
      ...(element.innerText ?? '').split('\n'),
      ...Array.from(element.querySelectorAll('h1,h2,h3,h4,p,span')).slice(0, 16).map(part => part.innerText ?? ''),
    ].map(value => value.trim().slice(0, 140)).filter(Boolean);
    return [...new Set(text)].slice(0, 10);
  };
  const linkOf = element => {
    const links = element.querySelectorAll('a[href]');
    return element.closest('a[href]')?.href ?? (links.length === 1 ? links[0].href : null);
  };
  const selectedTitles = new Set(targets.map(item => normalized(item.title)).filter(Boolean));
  const selectedUrls = new Set(targets.map(item => item.href).filter(Boolean));
  const state = window.__qarryWebsiteSelection ??= { marked: [], listener: null };
  for (const { node, outline, offset } of state.marked) {
    node.style.outline = outline;
    node.style.outlineOffset = offset;
  }
  state.marked = [];
  if (selectedTitles.size || selectedUrls.size) {
    const matches = [...document.querySelectorAll(rows)].filter(node => {
      if (!node.getClientRects().length) return false;
      if (selectedUrls.has(linkOf(node))) return true;
      return textOf(node).some(value => selectedTitles.has(normalized(value)));
    });
    for (const node of matches.filter(candidate => !matches.some(other => other !== candidate && candidate.contains(other))).slice(0, 80)) {
      state.marked.push({ node, outline: node.style.outline, offset: node.style.outlineOffset });
      node.style.outline = '2px solid #2851c7';
      node.style.outlineOffset = '-2px';
    }
    if (revealSelection) state.marked[0]?.node.scrollIntoView({ block: 'nearest' });
  }

  if (state.listener) window.removeEventListener('click', state.listener, true);
  state.listener = null;
  if (!picking) return;
  state.listener = event => {
    if (!event.isTrusted || !(event.target instanceof HTMLElement)) return;
    const node = event.target.closest(rows) ?? event.target;
    const text = [...new Set([...textOf(event.target), ...textOf(node)])].slice(0, 12);
    const neighborText = new Set();
    for (let group = node, depth = 0; group.parentElement && depth < 4; group = group.parentElement, depth++) {
      const peers = Array.from(group.parentElement.children)
        .filter(element => element !== group && element.tagName === group.tagName).slice(0, 8);
      for (const peer of peers) {
        const row = peer.matches(rows) ? peer : peer.querySelector(rows);
        if (row) textOf(row).slice(0, 3).forEach(value => neighborText.add(value));
      }
    }
    if (!text.length && !linkOf(node)) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    const payload = JSON.stringify({ href: linkOf(node), text, nearby: [...neighborText].slice(0, 16) });
    window.location.href = 'qarry-preview://element/select?value=' + encodeURIComponent(payload);
  };
  window.addEventListener('click', state.listener, true);
}
