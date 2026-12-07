// On narrow screens the docs' sidebar starts folded.
if (window.matchMedia('(max-width: 900px)').matches) document.querySelector('.sidebar details')?.removeAttribute('open');

// The clip nearest the middle of the screen plays once scrolling settles; the others pause and dim.
// A clip that takes over starts from the beginning, and one that loses focus rewinds to its first frame. Clips near the screen load ahead of time.
// Readers who ask for reduced motion get still posters with controls instead.
(() => {
  const clips = [...document.querySelectorAll('video[data-src]')];
  if (!clips.length) return;
  const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const load = (v) => { if (!v.src) v.src = v.dataset.src; };
  if (still || !('IntersectionObserver' in window)) {
    clips.forEach((v) => { v.controls = true; v.preload = 'none'; load(v); });
    return;
  }
  document.body.classList.add('focus-clips');
  const near = new IntersectionObserver((entries) => {
    for (const e of entries) if (e.isIntersecting) load(e.target);
  }, { rootMargin: '400px 0px' });
  clips.forEach((v) => near.observe(v));

  let current = null;
  /** The clip whose centre is nearest the viewport's centre, if at least half of it is on screen. */
  function focused() {
    const mid = innerHeight / 2;
    let best = null, bestDistance = Infinity;
    for (const v of clips) {
      const r = v.getBoundingClientRect();
      const shown = Math.min(r.bottom, innerHeight) - Math.max(r.top, 0);
      if (shown < r.height / 2) continue;
      const d = Math.abs(r.top + r.height / 2 - mid);
      if (d < bestDistance) { best = v; bestDistance = d; }
    }
    return best;
  }
  function settle() {
    const next = document.hidden ? null : focused();
    if (next === current) { if (next && next.paused) next.play().catch(() => {}); return; }
    if (current) { current.pause(); current.currentTime = 0; current.closest('.shot')?.classList.remove('in-focus'); }
    current = next;
    if (current) {
      load(current);
      current.currentTime = 0;
      current.play().catch(() => {});
      current.closest('.shot')?.classList.add('in-focus');
    }
  }
  let timer;
  const onScroll = () => { clearTimeout(timer); timer = setTimeout(settle, 140); };
  addEventListener('scroll', onScroll, { passive: true });
  addEventListener('resize', onScroll);
  document.addEventListener('visibilitychange', settle);
  settle();
})();

// "Copy" on the landing page's prompt.
document.querySelectorAll('[data-copy]').forEach((box) => {
  const button = box.querySelector('.copy');
  const text = box.querySelector('.prompt-text').textContent.trim();
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(text);
      button.textContent = 'Copied';
    } catch {
      getSelection().selectAllChildren(box.querySelector('.prompt-text'));
      button.textContent = 'Selected';
    }
    setTimeout(() => { button.textContent = 'Copy'; }, 2000);
  });
});
