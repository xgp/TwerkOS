// On narrow screens the docs' sidebar starts folded.
if (window.matchMedia('(max-width: 900px)').matches) document.querySelector('.sidebar details')?.removeAttribute('open');

// Clips play only while on screen, and not at all for readers who ask for reduced motion.
(() => {
  const clips = document.querySelectorAll('video[data-src]');
  const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const load = (v) => { if (!v.src) { v.src = v.dataset.src; } };
  if (still || !('IntersectionObserver' in window)) {
    clips.forEach((v) => { v.controls = true; v.preload = 'none'; load(v); });
    return;
  }
  const seen = new IntersectionObserver((entries) => {
    for (const e of entries) {
      const v = e.target;
      if (e.isIntersecting) { load(v); v.play().catch(() => {}); } else v.pause();
    }
  }, { rootMargin: '120px 0px', threshold: 0.25 });
  clips.forEach((v) => seen.observe(v));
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
