// The overlay the narrated recordings draw into every page (record-narrated.mjs, record-migration.mjs).

// The caption at the bottom and a cursor, drawn into every page (recordings do not show the mouse).
// It also draws the number of the current sentence in the bottom 6px (MARK_BITS bits, each as a
// white-black or black-white pair of 8px squares), so that assemble-narrated.mjs can find in the
// video, which does not keep wall-clock time, the frame where each sentence starts. That strip is
// cropped from the final video.
export const MARK_BITS = 6;
export const OVERLAY = ({ caption, x, y, mark, bits }) => {
  const add = () => {
    let k = document.getElementById('__media_mark');
    if (!k) {
      k = document.createElement('div');
      k.id = '__media_mark';
      k.style.cssText = 'position:fixed;left:0;bottom:0;height:6px;display:flex;z-index:2147483647;pointer-events:none';
      document.documentElement.appendChild(k);
    }
    k.innerHTML = Array.from({ length: bits }, (_, i) => {
      const on = (mark >> i) & 1;
      const sq = (w) => `<i style="display:block;width:8px;height:6px;background:${w ? '#fff' : '#000'}"></i>`;
      return sq(on) + sq(!on);
    }).join('');
    let c = document.getElementById('__media_caption');
    if (!c) {
      c = document.createElement('div');
      c.id = '__media_caption';
      c.style.cssText = 'position:fixed;left:50%;bottom:26px;transform:translateX(-50%);z-index:2147483647;background:rgba(17,24,39,.92);color:#fff;font:500 22px/1.35 system-ui,-apple-system,sans-serif;padding:12px 22px;border-radius:12px;box-shadow:0 8px 24px rgba(0,0,0,.25);pointer-events:none;max-width:1040px;width:max-content;text-align:center';
      document.documentElement.appendChild(c);
    }
    c.textContent = caption;
    c.style.display = caption ? 'block' : 'none';
    let m = document.getElementById('__media_cursor');
    if (!m) {
      m = document.createElement('div');
      m.id = '__media_cursor';
      m.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24"><path d="M3 2l7.5 19 2.6-7.9L21 10.5z" fill="#111" stroke="#fff" stroke-width="1.6" stroke-linejoin="round"/></svg>';
      m.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none';
      document.documentElement.appendChild(m);
      document.addEventListener('mousemove', (e) => { m.style.left = e.clientX - 3 + 'px'; m.style.top = e.clientY - 2 + 'px'; }, true);
    }
    m.style.left = x - 3 + 'px';
    m.style.top = y - 2 + 'px';
    // The development container's "temporary admin" warning and the console's first-visit tips are not part of the product.
    if (location.pathname.startsWith('/admin/') && !document.getElementById('__media_style')) {
      const s = document.createElement('style');
      s.id = '__media_style';
      s.textContent = '.pf-v5-c-banner, .pf-c-banner, [class*="pf-v5-c-banner"], .pf-v5-c-popover { display:none !important }';
      document.head.appendChild(s);
    }
  };
  if (document.documentElement) add();
  else document.addEventListener('DOMContentLoaded', add);
};
